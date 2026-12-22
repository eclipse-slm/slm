package org.eclipse.slm.resource_management.common.resources.query;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.access.AccessSql;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.ports.ICapabilitiesManager;
import org.eclipse.slm.resource_management.common.resources.ResourceLocationsChangedEvent;
import org.eclipse.slm.resource_management.common.resources.query.ResourceFilter.Dimension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Lists, counts and changes many resources at once. Everything is filtered, sorted and counted by the database, with
 * the number of statements independent of the number of resources; built for installations with tens of thousands.
 *
 * <p>The access is the same as for {@code GET /resources}: resources the user may change ({@link AccessMode#WRITE}),
 * without the entries that stand for clusters.
 *
 * <p>SQL instead of JPQL, because it joins tables of other modules: the access policies ({@code common.access}) and
 * {@code capability_service_entity} (module resource_management.features.capabilities). Other modules add sort orders and
 * filters with a {@link ResourceQueryExtension}.
 */
@Service
public class ResourceQueryService {

    public static final int MAX_PAGE_SIZE = 200;

    public static final int MAX_IDS = 20_000;

    private static final int BATCH_SIZE = 1000;

    // ToDo: clusters - include a more specific property to differentiate between cluster/non-clusters
    private static final String NO_CLUSTER = "(r.ip IS NULL OR r.ip NOT LIKE '%-cluster%')";

    private static final String FROM = " FROM basic_resource r"
            + " LEFT JOIN resource_search_data d ON d.resource_id = r.uuid";

    private static final String UPDATE_AVAILABLE = "d.available_firmware_version IS NOT NULL";

    private static final String NO_CAPABILITY =
            "r.uuid NOT IN (SELECT c.resource_id FROM capability_service_entity c WHERE c.resource_id IS NOT NULL)";

    private static final String NO_LOCATION = "r.location_id IS NULL";

    private final NamedParameterJdbcTemplate jdbc;
    private final LocationHandler locationHandler;
    private final Optional<ICapabilitiesManager> capabilitiesManager;
    private final ApplicationEventPublisher events;
    private final ResourceQueryExtensions extensions;

    public ResourceQueryService(NamedParameterJdbcTemplate jdbc, LocationHandler locationHandler,
                                Optional<ICapabilitiesManager> capabilitiesManager, ApplicationEventPublisher events,
                                ResourceQueryExtensions extensions) {
        this.jdbc = jdbc;
        this.locationHandler = locationHandler;
        this.capabilitiesManager = capabilitiesManager;
        this.events = events;
        this.extensions = extensions;
    }

    // region Conditions

    /** WHERE clause of a filter with its parameters and the extensions whose tables it needs. */
    private record Where(String sql, MapSqlParameterSource parameters, Set<ResourceQueryExtension> extensions) {

        String from() {
            return this.from(Set.of());
        }

        String from(Collection<ResourceQueryExtension> more) {
            var all = new LinkedHashSet<>(this.extensions);
            all.addAll(more);
            return FROM + all.stream().map(ResourceQueryExtension::join).collect(Collectors.joining());
        }
    }

    /** The accessible resources that match the filter, without the condition {@code except} of it (for facets). */
    private Where where(ResourceFilter filter, Set<UUID> locations, Dimension except, UserContext userContext) {
        var parameters = new MapSqlParameterSource();
        var conditions = new ArrayList<String>();
        conditions.add(NO_CLUSTER);
        conditions.add(access(userContext, parameters));
        if (has(filter.q()) && except != Dimension.TEXT) {
            conditions.add("(r.hostname LIKE :q ESCAPE '!' OR r.ip LIKE :q ESCAPE '!'"
                    + " OR d.product LIKE :q ESCAPE '!' OR d.manufacturer LIKE :q ESCAPE '!')");
            parameters.addValue("q", "%" + filter.q().strip().replaceAll("[!%_]", "!$0") + "%");
        }
        if (filter.locationId() != null && except != Dimension.LOCATION) {
            if (locations.isEmpty()) {
                conditions.add("1 = 0");
            } else {
                conditions.add("r.location_id IN (:locations)");
                parameters.addValue("locations", strings(locations));
            }
        }
        if (has(filter.product()) && except != Dimension.PRODUCT) {
            conditions.add("d.product = :product");
            parameters.addValue("product", filter.product());
        }
        if (has(filter.manufacturer()) && except != Dimension.MANUFACTURER) {
            conditions.add("d.manufacturer = :manufacturer");
            parameters.addValue("manufacturer", filter.manufacturer());
        }
        if (filter.capabilityId() != null && except != Dimension.CAPABILITY) {
            conditions.add("r.uuid IN (SELECT c.resource_id FROM capability_service_entity c"
                    + " WHERE c.capability_id = :capability)");
            parameters.addValue("capability", filter.capabilityId().toString());
        }
        if (filter.state() != null && except != Dimension.STATE) {
            conditions.add(switch (filter.state()) {
                case UPDATE_AVAILABLE -> UPDATE_AVAILABLE;
                case NO_CAPABILITY -> NO_CAPABILITY;
                case NO_LOCATION -> NO_LOCATION;
            });
        }
        var needed = new LinkedHashSet<ResourceQueryExtension>();
        for (var chosen : this.extensions.filtersOf(filter)) {
            conditions.add(chosen.expression() + " = :ext_" + chosen.key());
            parameters.addValue("ext_" + chosen.key(), filter.extensions().get(chosen.key()));
            needed.add(chosen.extension());
        }
        return new Where(" WHERE " + String.join(" AND ", conditions), parameters, needed);
    }

    private static String access(UserContext userContext, MapSqlParameterSource parameters) {
        return AccessSql.condition(userContext, AccessControlObjectType.RESOURCE, AccessMode.WRITE, "r.uuid", parameters);
    }

    private static boolean has(String value) {
        return value != null && !value.isBlank();
    }

    private Set<UUID> locationsOf(ResourceFilter filter) {
        return filter.locationId() == null ? Set.of() : this.locationHandler.getSubtreeIds(filter.locationId());
    }

    private long count(Where where) {
        return Objects.requireNonNull(
                this.jdbc.queryForObject("SELECT COUNT(*)" + where.from() + where.sql(), where.parameters(), Long.class));
    }

    private static List<String> strings(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).toList();
    }

    private static UUID uuid(ResultSet row, String column) throws SQLException {
        var value = row.getString(column);
        return value == null ? null : UUID.fromString(value);
    }

    // endregion

    // region Queries

    /** @param sort a {@link ResourceSort} or the sort key of a {@link ResourceQueryExtension} */
    @Transactional(readOnly = true)
    public ResourcePage query(ResourceFilter filter, String sort, SortDirection direction, int page, int size,
                              UserContext userContext) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "page must be at least 0 and size between 1 and " + MAX_PAGE_SIZE);
        }
        var order = this.extensions.order(sort);
        var where = this.where(filter, this.locationsOf(filter), null, userContext);
        var total = this.count(where);
        if ((long) page * size >= total) {
            return new ResourcePage(List.of(), total, page, size);
        }
        where.parameters().addValue("limit", size).addValue("offset", (long) page * size);
        var items = this.jdbc.query("SELECT r.uuid, r.asset_id, r.location_id, r.ip, r.hostname, r.firmware_version,"
                + " r.driver_id, d.product, d.manufacturer, d.available_firmware_version"
                + where.from(order.extension() == null ? Set.of() : Set.of(order.extension())) + order.join()
                + where.sql() + orderBy(order.expression(), direction) + " LIMIT :limit OFFSET :offset",
                where.parameters(), (row, i) -> {
                    var item = new ResourceQueryItem(uuid(row, "uuid"));
                    item.setAssetId(row.getString("asset_id"));
                    item.setLocationId(uuid(row, "location_id"));
                    item.setIp(row.getString("ip"));
                    item.setHostname(row.getString("hostname"));
                    item.setFirmwareVersion(row.getString("firmware_version"));
                    item.setDriverId(row.getString("driver_id"));
                    item.setProduct(row.getString("product"));
                    item.setManufacturer(row.getString("manufacturer"));
                    item.setAvailableFirmwareVersion(row.getString("available_firmware_version"));
                    return item;
                });
        this.addDetails(items, userContext);
        return new ResourcePage(items, total, page, size);
    }

    /** Resources without the value come last in both directions; the id makes the order unique for paging. */
    private static String orderBy(String expression, SortDirection direction) {
        return " ORDER BY " + expression + " IS NULL, " + expression + " " + direction
                + ", NATURAL_SORT_KEY(r.hostname), r.uuid";
    }

    private void addDetails(List<ResourceQueryItem> items, UserContext userContext) {
        var ids = items.stream().map(ResourceQueryItem::getId).toList();
        var capabilityServices = this.capabilitiesManager.map(m -> m.getCapabilityServiceIdsOfResources(ids)).orElse(Map.of());
        var clusterMembers = this.capabilitiesManager.map(m -> m.getClusterMembers(ids)).orElse(Set.of());
        var parameters = new MapSqlParameterSource("ids", strings(ids));
        // Only the remote accesses the user may see (each has its own policy, e.g. with another owner group)
        var accessible = AccessSql.condition(userContext, AccessControlObjectType.REMOTE_ACCESS, AccessMode.WRITE,
                "a.uuid", parameters);
        var remoteAccesses = new HashMap<UUID, List<UUID>>();
        this.jdbc.query("SELECT a.uuid, a.resource_id FROM remote_access a WHERE a.resource_id IN (:ids) AND "
                + accessible, parameters, row -> {
            remoteAccesses.computeIfAbsent(uuid(row, "resource_id"), id -> new ArrayList<>()).add(uuid(row, "uuid"));
        });
        for (var item : items) {
            item.setCapabilityServiceIds(capabilityServices.getOrDefault(item.getId(), List.of()));
            item.setClusterMember(clusterMembers.contains(item.getId()));
            item.setRemoteAccessIds(remoteAccesses.getOrDefault(item.getId(), List.of()));
        }
    }

    /**
     * Resources with the same values, counted by the database. Checking the access is the expensive part of the
     * statements, so one statement gives the numbers of several facets instead of one for each.
     *
     * @param extensions values of the filters of the extensions, by their keys
     */
    private record Group(String product, String manufacturer, UUID locationId, String update, boolean noCapability,
                         Map<String, String> extensions, long count) {
    }

    private List<Group> groups(Where where, Collection<ResourceQueryExtensions.ExtensionFilter> filters) {
        var columns = filters.stream().map(filter -> ", " + filter.expression() + " AS ext_" + filter.key()).collect(Collectors.joining());
        var names = filters.stream().map(filter -> ", ext_" + filter.key()).collect(Collectors.joining());
        return this.jdbc.query("SELECT d.product AS product, d.manufacturer AS manufacturer, r.location_id AS location_id,"
                        + " d.available_firmware_version AS version, " + NO_CAPABILITY + " AS no_capability, COUNT(*) AS number"
                        + columns + where.from(filters.stream().map(ResourceQueryExtensions.ExtensionFilter::extension).toList())
                        + where.sql() + " GROUP BY product, manufacturer, location_id, version, no_capability" + names,
                where.parameters(), (row, i) -> {
                    var values = new HashMap<String, String>();
                    for (var filter : filters) {
                        values.put(filter.key(), row.getString("ext_" + filter.key()));
                    }
                    return new Group(row.getString("product"), row.getString("manufacturer"), uuid(row, "location_id"),
                            row.getString("version"), row.getBoolean("no_capability"), values, row.getLong("number"));
                });
    }

    private static long count(List<Group> groups, Predicate<Group> condition) {
        return groups.stream().filter(condition).mapToLong(Group::count).sum();
    }

    @Transactional(readOnly = true)
    public ResourceFacets facets(ResourceFilter filter, UserContext userContext) {
        var locations = this.locationsOf(filter);
        // Without a filter of its own a facet counts the same resources as all others of that kind
        var all = new ArrayList<Group>();
        var free = this.extensions.filters().stream().filter(ext -> !filter.extensions().containsKey(ext.key())).toList();
        if (!has(filter.product()) || !has(filter.manufacturer()) || filter.locationId() == null || filter.state() == null
                || !free.isEmpty()) {
            all.addAll(this.groups(this.where(filter, locations, null, userContext), free));
        }
        Function<Dimension, List<Group>> without = dimension ->
                this.groups(this.where(filter, locations, dimension, userContext), List.of());
        var extensionFacets = new LinkedHashMap<String, List<ResourceFacets.ValueCount>>();
        for (var ext : this.extensions.filters()) {
            extensionFacets.put(ext.key(), countExtension(ext, free.contains(ext) ? all
                    : this.groups(this.where(filter.withoutExtension(ext.key()), locations, null, userContext), List.of(ext))));
        }
        return new ResourceFacets(
                countValues(has(filter.product()) ? without.apply(Dimension.PRODUCT) : all, Group::product),
                countValues(has(filter.manufacturer()) ? without.apply(Dimension.MANUFACTURER) : all, Group::manufacturer),
                this.countCapabilities(this.where(filter, locations, Dimension.CAPABILITY, userContext)),
                countLocations(filter.locationId() != null ? without.apply(Dimension.LOCATION) : all),
                countStates(filter.state() != null ? without.apply(Dimension.STATE) : all),
                extensionFacets);
    }

    private static List<ResourceFacets.ValueCount> countExtension(ResourceQueryExtensions.ExtensionFilter ext, List<Group> groups) {
        return ext.filter().values().stream()
                .map(value -> new ResourceFacets.ValueCount(value,
                        count(groups, group -> value.equals(group.extensions().get(ext.key())))))
                .toList();
    }

    private static List<ResourceFacets.ValueCount> countValues(List<Group> groups, Function<Group, String> value) {
        // Like the filter (collation of the database), upper and lower case are the same
        var counts = new TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER);
        groups.stream().filter(group -> value.apply(group) != null)
                .forEach(group -> counts.merge(value.apply(group), group.count(), Long::sum));
        return counts.entrySet().stream()
                .map(entry -> new ResourceFacets.ValueCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(ResourceFacets.ValueCount::count).reversed())
                .toList();
    }

    private List<ResourceFacets.IdCount> countCapabilities(Where where) {
        return this.jdbc.query("SELECT cs.capability_id AS id, COUNT(DISTINCT r.uuid) AS number" + where.from()
                        + " JOIN capability_service_entity cs ON cs.resource_id = r.uuid" + where.sql()
                        + " AND cs.capability_id IS NOT NULL GROUP BY cs.capability_id ORDER BY number DESC, id",
                where.parameters(), (row, i) -> new ResourceFacets.IdCount(uuid(row, "id"), row.getLong("number")));
    }

    private static List<ResourceFacets.IdCount> countLocations(List<Group> groups) {
        return groups.stream().filter(group -> group.locationId() != null)
                .collect(Collectors.groupingBy(Group::locationId, Collectors.summingLong(Group::count)))
                .entrySet().stream()
                .map(entry -> new ResourceFacets.IdCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(ResourceFacets.IdCount::count).reversed()
                        .thenComparing(ResourceFacets.IdCount::id))
                .toList();
    }

    private static List<ResourceFacets.StateCount> countStates(List<Group> groups) {
        return List.of(
                new ResourceFacets.StateCount(ResourceState.UPDATE_AVAILABLE, count(groups, group -> group.update() != null)),
                new ResourceFacets.StateCount(ResourceState.NO_CAPABILITY, count(groups, Group::noCapability)),
                new ResourceFacets.StateCount(ResourceState.NO_LOCATION, count(groups, group -> group.locationId() == null)));
    }

    @Transactional(readOnly = true)
    public ResourceIds ids(ResourceFilter filter, UserContext userContext) {
        var where = this.where(filter, this.locationsOf(filter), null, userContext);
        var ids = this.findIds(where, MAX_IDS + 1);
        if (ids.size() <= MAX_IDS) {
            return new ResourceIds(ids, ids.size(), false);
        }
        return new ResourceIds(ids.subList(0, MAX_IDS), this.count(where), true);
    }

    private List<UUID> findIds(Where where, int limit) {
        where.parameters().addValue("limit", limit);
        return this.jdbc.query("SELECT r.uuid" + where.from() + where.sql() + " ORDER BY r.uuid LIMIT :limit",
                where.parameters(), (row, i) -> uuid(row, "uuid"));
    }

    /** Names of the given resources; the ones that do not exist or are not accessible are left out. */
    @Transactional(readOnly = true)
    public List<ResourceLookupItem> lookup(Collection<UUID> ids, UserContext userContext) {
        if (ids == null || ids.size() > ResourceLookupRequest.MAX_IDS || ids.stream().anyMatch(Objects::isNull)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ids must contain at most " + ResourceLookupRequest.MAX_IDS + " ids");
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        var parameters = new MapSqlParameterSource("ids", strings(ids));
        return this.jdbc.query("SELECT r.uuid, r.hostname, r.ip FROM basic_resource r WHERE r.uuid IN (:ids) AND "
                        + access(userContext, parameters), parameters,
                (row, i) -> new ResourceLookupItem(uuid(row, "uuid"), row.getString("hostname"), row.getString("ip")));
    }

    @Transactional(readOnly = true)
    public ResourceSummary summary(UserContext userContext) {
        var groups = this.groups(this.where(ResourceFilter.ALL, Set.of(), null, userContext), List.of());
        var updatesPerLocation = groups.stream().filter(group -> group.locationId() != null && group.update() != null)
                .collect(Collectors.groupingBy(Group::locationId, Collectors.summingLong(Group::count)));
        var locations = countLocations(groups).stream()
                .map(location -> new ResourceSummary.LocationCount(location.id(), location.count(),
                        updatesPerLocation.getOrDefault(location.id(), 0L)))
                .toList();
        var updates = groups.stream().filter(group -> group.update() != null)
                .collect(Collectors.groupingBy(group -> Arrays.asList(group.product(), group.update()),
                        Collectors.summingLong(Group::count)))
                .entrySet().stream()
                .map(entry -> new ResourceSummary.UpdateCount(entry.getKey().get(0), entry.getKey().get(1), entry.getValue()))
                .sorted(Comparator.comparingLong(ResourceSummary.UpdateCount::devices).reversed()
                        .thenComparing(ResourceSummary.UpdateCount::product, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ResourceSummary.UpdateCount::version))
                .toList();
        return new ResourceSummary(count(groups, group -> true), count(groups, group -> group.update() != null),
                count(groups, group -> group.locationId() == null), count(groups, Group::noCapability), locations, updates);
    }

    // endregion

    /**
     * Sets or removes the location of many resources. The set of resources is fixed at the start (a filter is resolved
     * once); the access is checked again for each of them by the statement that changes it.
     */
    @Transactional
    public BulkResult setLocation(BulkLocationRequest request, UserContext userContext) {
        if (request == null || (request.ids() == null) == (request.filter() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Either ids or filter must be given");
        }
        if (request.ids() != null && (request.ids().size() > BulkLocationRequest.MAX_IDS
                || request.ids().stream().anyMatch(Objects::isNull))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ids must contain at most " + BulkLocationRequest.MAX_IDS + " ids");
        }
        if (request.locationId() != null && this.locationHandler.getSubtreeIds(request.locationId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Location '" + request.locationId() + "' not found");
        }

        var targets = request.ids() != null ? List.copyOf(new LinkedHashSet<>(request.ids()))
                : this.findIds(this.where(request.filter(), this.locationsOf(request.filter()), null, userContext), Integer.MAX_VALUE);
        var changed = new ArrayList<UUID>();
        var skipped = new ArrayList<BulkResult.Skipped>();
        for (var start = 0; start < targets.size(); start += BATCH_SIZE) {
            var batch = targets.subList(start, Math.min(start + BATCH_SIZE, targets.size()));
            var parameters = new MapSqlParameterSource("ids", strings(batch));
            parameters.addValue("location", request.locationId() == null ? null : request.locationId().toString());
            var accessible = access(userContext, parameters);
            // Locks the rows, so that the ones reported as changed are the ones the update changes
            var toChange = new HashSet<UUID>();
            var found = new HashSet<UUID>();
            this.jdbc.query("SELECT r.uuid, r.location_id <=> :location AS unchanged FROM basic_resource r"
                    + " WHERE r.uuid IN (:ids) AND " + accessible + " FOR UPDATE", parameters, row -> {
                found.add(uuid(row, "uuid"));
                if (!row.getBoolean("unchanged")) {
                    toChange.add(uuid(row, "uuid"));
                }
            });
            if (!toChange.isEmpty()) {
                parameters.addValue("ids", strings(toChange));
                this.jdbc.update("UPDATE basic_resource r SET r.location_id = :location WHERE r.uuid IN (:ids) AND "
                        + accessible, parameters);
            }
            for (var id : batch) {
                if (toChange.contains(id)) {
                    changed.add(id);
                } else {
                    skipped.add(new BulkResult.Skipped(id,
                            found.contains(id) ? BulkResult.BulkSkipReason.UNCHANGED : BulkResult.BulkSkipReason.NOT_FOUND));
                }
            }
        }
        if (!changed.isEmpty()) {
            this.events.publishEvent(new ResourceLocationsChangedEvent(List.copyOf(changed)));
        }
        return new BulkResult(changed.size(), skipped);
    }
}
