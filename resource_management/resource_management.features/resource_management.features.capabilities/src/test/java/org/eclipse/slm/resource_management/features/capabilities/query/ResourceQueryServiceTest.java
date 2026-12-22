package org.eclipse.slm.resource_management.features.capabilities.query;

import jakarta.persistence.EntityManager;
import org.eclipse.slm.common.access.AccessControlPolicyRepository;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.access.AccessSql;
import org.eclipse.slm.resource_management.common.location.Location;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.location.LocationLevel;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessEntity;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.query.BulkLocationRequest;
import org.eclipse.slm.resource_management.common.resources.query.BulkResult;
import org.eclipse.slm.resource_management.common.resources.query.ResourceFacets;
import org.eclipse.slm.resource_management.common.resources.query.ResourceFilter;
import org.eclipse.slm.resource_management.common.resources.query.ResourceLookupItem;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryItem;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryService;
import org.eclipse.slm.resource_management.common.resources.query.ResourceState;
import org.eclipse.slm.resource_management.common.resources.query.ResourceSummary;
import org.eclipse.slm.resource_management.common.resources.query.SortDirection;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchData;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceClass;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ResourceQueryServiceTest {

    private static final UserContext ADMIN = new UserContext(Set.of(), true);
    private static final UserContext ALICE = new UserContext(Set.of("/a"), false);
    private static final UserContext BOB = new UserContext(Set.of("/b"), false);
    private static final UserContext NOBODY = new UserContext(Set.of(), false);
    private static final UUID DOCKER = UUID.randomUUID();
    private static final UUID K3S = UUID.randomUUID();

    @Autowired EntityManager entityManager;
    @Autowired ResourceQueryService service;
    @Autowired LocationHandler locations;
    @Autowired AccessControlService accessControl;
    @Autowired AccessControlPolicyRepository policies;
    @Autowired NamedParameterJdbcTemplate jdbc;

    private Location site;
    private Location hall;
    private Location line;
    private Location otherSite;
    private UUID plc2;
    private UUID plc10;
    private UUID ipc;
    private UUID bobs;
    private UUID cluster;

    @BeforeEach
    void setUp() {
        site = location("Plant 1", null, LocationLevel.SITE);
        hall = location("Hall A", site, LocationLevel.AREA);
        line = location("Line 1", hall, LocationLevel.LINE);
        otherSite = location("Plant 2", null, null);

        plc2 = device("plc-2", "10.0.0.9", "PLC X", "Acme", "1.0", "2.0", line, "/a");
        plc10 = device("plc-10", "10.0.0.10", "PLC X", "Acme", "2.0", null, site, "/a");
        ipc = device("ipc_1", "10.0.1.1", "IPC", "Other", null, null, null, "/a");
        bobs = device("bob", null, null, null, null, null, otherSite, "/b");
        cluster = device("k3s", "abc-cluster", null, null, null, null, null, "/a");

        capability(plc2, DOCKER, CapabilityServiceClass.DEVICE, null);
        capability(plc2, K3S, CapabilityServiceClass.DEVICE, null);
        capability(plc10, DOCKER, CapabilityServiceClass.DEVICE, null);
        capability(cluster, K3S, CapabilityServiceClass.CLUSTER, new HashMap<>(Map.of(ipc, "server")));
        entityManager.flush();
        entityManager.clear();
    }

    private Location location(String name, Location parent, LocationLevel level) {
        return locations.addLocation(new Location(UUID.randomUUID(), name, parent == null ? null : parent.getId(), level));
    }

    private UUID device(String hostname, String ip, String product, String manufacturer, String firmware,
                        String update, Location location, String owner) {
        var device = new BasicResource(UUID.randomUUID());
        device.setHostname(hostname);
        device.setIp(ip);
        device.setFirmwareVersion(firmware);
        device.setLocationId(location == null ? null : location.getId());
        entityManager.persist(device);
        if (product != null) {
            var data = new ResourceSearchData(device.getId());
            data.setProduct(product);
            data.setManufacturer(manufacturer);
            data.setAvailableFirmwareVersion(update);
            entityManager.persist(data);
        }
        accessControl.createSingleObjectPolicy("resource_" + device.getId(), owner,
                AccessControlObjectType.RESOURCE, device.getId());
        return device.getId();
    }

    private UUID capability(UUID resourceId, UUID capabilityId, CapabilityServiceClass type, Map<UUID, String> members) {
        var entity = new CapabilityServiceEntity(UUID.randomUUID());
        entity.setResourceId(resourceId);
        entity.setCapabilityId(capabilityId);
        entity.setServiceClass(type);
        entity.setMemberMapping(members);
        entityManager.persist(entity);
        return entity.getId();
    }

    private static ResourceFilter text(String q) {
        return new ResourceFilter(q, null, null, null, null, null);
    }

    private static ResourceFilter at(Location location) {
        return new ResourceFilter(null, location.getId(), null, null, null, null);
    }

    private static ResourceFilter state(ResourceState state) {
        return new ResourceFilter(null, null, null, null, null, state);
    }

    private List<UUID> find(ResourceFilter filter, UserContext user) {
        return find(filter, "hostname", SortDirection.asc, user);
    }

    private List<UUID> find(ResourceFilter filter, String sort, SortDirection direction, UserContext user) {
        return service.query(filter, sort, direction, 0, 50, user).items().stream().map(ResourceQueryItem::getId).toList();
    }

    // region Access

    @Test
    void onlyAccessibleDevicesAreListedAndCounted() {
        assertThat(find(ResourceFilter.ALL, ADMIN)).containsExactly(bobs, ipc, plc2, plc10);
        assertThat(find(ResourceFilter.ALL, ALICE)).containsExactly(ipc, plc2, plc10);
        assertThat(find(ResourceFilter.ALL, BOB)).containsExactly(bobs);
        assertThat(find(ResourceFilter.ALL, NOBODY)).isEmpty();

        assertThat(service.query(ResourceFilter.ALL, "hostname", SortDirection.asc, 0, 1, ALICE).total()).isEqualTo(3);
        assertThat(service.ids(ResourceFilter.ALL, ALICE).ids()).containsExactlyInAnyOrder(ipc, plc2, plc10);
        assertThat(service.summary(BOB).total()).isEqualTo(1);
        assertThat(service.summary(NOBODY)).isEqualTo(new ResourceSummary(0, 0, 0, 0, List.of(), List.of()));
        assertThat(service.facets(ResourceFilter.ALL, BOB).products()).isEmpty();
        assertThat(service.facets(ResourceFilter.ALL, BOB).locations())
                .containsExactly(new ResourceFacets.IdCount(otherSite.getId(), 1));
    }

    /** The SQL condition has to stay the same as the check of the access library. */
    @ParameterizedTest
    @EnumSource(AccessMode.class)
    void sqlConditionEqualsAccessControlService(AccessMode mode) {
        accessControl.createSingleObjectPolicy("read", "/users/42", AccessControlObjectType.RESOURCE, ipc, AccessLevel.READ);
        accessControl.createSingleObjectPolicy("operate", "/users/42", AccessControlObjectType.RESOURCE, plc2, AccessLevel.OPERATE);
        var old = accessControl.createSingleObjectPolicy("old", "/users/42", AccessControlObjectType.RESOURCE, plc10);
        old.setAccessLevel(null);
        policies.save(old);
        accessControl.createSingleObjectPolicy("other type", "/users/42", AccessControlObjectType.REMOTE_ACCESS, bobs);
        entityManager.flush();

        var all = new HashSet<>(List.of(plc2, plc10, ipc, bobs, cluster));
        for (var user : List.of(ADMIN, ALICE, BOB, NOBODY,
                new UserContext(Set.of(), false, "", true, null), new UserContext(Set.of("/b"), false, "", false, "42"))) {
            var expected = accessControl.getAccessibleObjectIds(user, AccessControlObjectType.RESOURCE, mode).orElse(all);
            var parameters = new MapSqlParameterSource();
            var condition = AccessSql.condition(user, AccessControlObjectType.RESOURCE, mode, "r.uuid", parameters);
            var actual = jdbc.queryForList("SELECT r.uuid FROM basic_resource r WHERE " + condition, parameters, String.class)
                    .stream().map(UUID::fromString).toList();
            assertThat(actual).as("%s %s", user, mode).containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @Test
    void lookupLeavesOutWhatIsNotAccessible() {
        assertThat(service.lookup(List.of(plc2, bobs, UUID.randomUUID()), ALICE))
                .containsExactly(new ResourceLookupItem(plc2, "plc-2", "10.0.0.9"));
        assertThat(service.lookup(List.of(), ALICE)).isEmpty();
        var tooMany = new ArrayList<UUID>();
        for (var i = 0; i <= 1000; i++) {
            tooMany.add(UUID.randomUUID());
        }
        assertThatThrownBy(() -> service.lookup(tooMany, ALICE)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void remoteAccessesOfOthersAreNotShown() {
        var visible = remoteAccess(plc2, "/a");
        remoteAccess(plc2, "/b");

        var item = service.query(text("plc-2"), "hostname", SortDirection.asc, 0, 50, ALICE).items().get(0);

        assertThat(item.getRemoteAccessIds()).containsExactly(visible);
    }

    private UUID remoteAccess(UUID resourceId, String owner) {
        var entity = new RemoteAccessEntity(UUID.randomUUID());
        entity.setResourceId(resourceId);
        entity.setCredentialId(UUID.randomUUID());
        entityManager.persist(entity);
        accessControl.createSingleObjectPolicy("remote", owner, AccessControlObjectType.REMOTE_ACCESS, entity.getId());
        entityManager.flush();
        return entity.getId();
    }

    // endregion

    // region Filter, sort, page

    @Test
    void textMatchesHostnameIpProductAndManufacturer() {
        assertThat(find(text("PLC-"), ALICE)).containsExactly(plc2, plc10);
        assertThat(find(text("10.0.1"), ALICE)).containsExactly(ipc);
        assertThat(find(text("plc x"), ALICE)).containsExactly(plc2, plc10);
        assertThat(find(text("other"), ALICE)).containsExactly(ipc);
        assertThat(find(text("bob"), ALICE)).isEmpty();
        // no wildcards, no SQL
        assertThat(find(text("%"), ALICE)).isEmpty();
        assertThat(find(text("_"), ALICE)).containsExactly(ipc);
        assertThat(find(text("' OR 1=1 --"), ALICE)).isEmpty();
    }

    @Test
    void locationIncludesTheOnesBelowIt() {
        assertThat(find(at(site), ALICE)).containsExactly(plc2, plc10);
        assertThat(find(at(hall), ALICE)).containsExactly(plc2);
        assertThat(find(at(otherSite), ALICE)).isEmpty();
        assertThat(find(at(new Location("unknown")), ALICE)).isEmpty();
    }

    @Test
    void filtersAreCombined() {
        assertThat(find(state(ResourceState.UPDATE_AVAILABLE), ALICE)).containsExactly(plc2);
        assertThat(find(state(ResourceState.NO_CAPABILITY), ALICE)).containsExactly(ipc);
        assertThat(find(state(ResourceState.NO_LOCATION), ALICE)).containsExactly(ipc);
        assertThat(find(new ResourceFilter(null, null, "PLC X", "Acme", DOCKER, null), ALICE)).containsExactly(plc2, plc10);
        assertThat(find(new ResourceFilter("plc", site.getId(), "PLC X", null, K3S, ResourceState.UPDATE_AVAILABLE), ALICE))
                .containsExactly(plc2);
        assertThat(find(new ResourceFilter(null, null, "IPC", "Acme", null, null), ALICE)).isEmpty();
    }

    @Test
    void sortsNaturallyAndEmptyValuesLast() {
        assertThat(find(ResourceFilter.ALL, "hostname", SortDirection.desc, ALICE)).containsExactly(plc10, plc2, ipc);
        assertThat(find(ResourceFilter.ALL, "ip", SortDirection.asc, ADMIN)).containsExactly(plc2, plc10, ipc, bobs);
        assertThat(find(ResourceFilter.ALL, "ip", SortDirection.desc, ADMIN)).containsExactly(ipc, plc10, plc2, bobs);
        assertThat(find(ResourceFilter.ALL, "product", SortDirection.asc, ADMIN)).containsExactly(ipc, plc2, plc10, bobs);
        assertThat(find(ResourceFilter.ALL, "firmwareVersion", SortDirection.desc, ALICE)).containsExactly(plc10, plc2, ipc);
        assertThat(find(ResourceFilter.ALL, "location", SortDirection.asc, ADMIN)).containsExactly(plc10, plc2, bobs, ipc);
    }

    @Test
    void sortsLocationsByTheirPath() {
        var otherLine = device("cnc", null, null, null, null, null, location("Line 1", otherSite, LocationLevel.LINE), "/a");
        entityManager.flush();

        assertThat(find(ResourceFilter.ALL, "location", SortDirection.asc, ADMIN))
                .containsExactly(plc10, plc2, bobs, otherLine, ipc);
    }

    @Test
    void pagesDoNotOverlap() {
        var first = service.query(ResourceFilter.ALL, "product", SortDirection.asc, 0, 2, ALICE);
        var second = service.query(ResourceFilter.ALL, "product", SortDirection.asc, 1, 2, ALICE);
        var third = service.query(ResourceFilter.ALL, "product", SortDirection.asc, 2, 2, ALICE);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).hasSize(1).doesNotContainAnyElementsOf(first.items());
        assertThat(third.items()).isEmpty();
        assertThat(third.total()).isEqualTo(3);
        assertThatThrownBy(() -> service.query(ResourceFilter.ALL, "product", SortDirection.asc, 0, 201, ALICE))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.query(ResourceFilter.ALL, "product", SortDirection.asc, -1, 50, ALICE))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void itemsHaveAllDetails() {
        var items = service.query(ResourceFilter.ALL, "hostname", SortDirection.asc, 0, 50, ALICE).items();

        var item = items.get(1);
        assertThat(item.getId()).isEqualTo(plc2);
        assertThat(item.getProduct()).isEqualTo("PLC X");
        assertThat(item.getManufacturer()).isEqualTo("Acme");
        assertThat(item.getFirmwareVersion()).isEqualTo("1.0");
        assertThat(item.getAvailableFirmwareVersion()).isEqualTo("2.0");
        assertThat(item.getLocationId()).isEqualTo(line.getId());
        assertThat(item.getCapabilityServiceIds()).hasSize(2);
        assertThat(item.getClusterMember()).isFalse();
        assertThat(items.get(0).getClusterMember()).isTrue();
    }

    // endregion

    // region Facets and summary

    @Test
    void facetsIgnoreOnlyTheirOwnFilter() {
        var facets = service.facets(new ResourceFilter(null, null, "PLC X", null, null, null), ALICE);

        assertThat(facets.products()).containsExactly(new ResourceFacets.ValueCount("PLC X", 2), new ResourceFacets.ValueCount("IPC", 1));
        assertThat(facets.manufacturers()).containsExactly(new ResourceFacets.ValueCount("Acme", 2));
        assertThat(facets.capabilities()).containsExactly(new ResourceFacets.IdCount(DOCKER, 2), new ResourceFacets.IdCount(K3S, 1));
        assertThat(facets.locations()).containsExactlyInAnyOrder(new ResourceFacets.IdCount(site.getId(), 1),
                new ResourceFacets.IdCount(line.getId(), 1));
        assertThat(facets.states()).containsExactly(new ResourceFacets.StateCount(ResourceState.UPDATE_AVAILABLE, 1),
                new ResourceFacets.StateCount(ResourceState.NO_CAPABILITY, 0),
                new ResourceFacets.StateCount(ResourceState.NO_LOCATION, 0));

        var byState = service.facets(state(ResourceState.NO_LOCATION), ALICE);
        assertThat(byState.states()).contains(new ResourceFacets.StateCount(ResourceState.UPDATE_AVAILABLE, 1));
        assertThat(byState.products()).containsExactly(new ResourceFacets.ValueCount("IPC", 1));
    }

    @Test
    void summaryCountsPerLocationAndUpdate() {
        assertThat(service.summary(ALICE)).satisfies(summary -> {
            assertThat(summary.total()).isEqualTo(3);
            assertThat(summary.updateAvailable()).isEqualTo(1);
            assertThat(summary.withoutLocation()).isEqualTo(1);
            assertThat(summary.withoutCapability()).isEqualTo(1);
            assertThat(summary.locations()).containsExactlyInAnyOrder(
                    new ResourceSummary.LocationCount(site.getId(), 1, 0),
                    new ResourceSummary.LocationCount(line.getId(), 1, 1));
            assertThat(summary.updates()).containsExactly(new ResourceSummary.UpdateCount("PLC X", "2.0", 1));
        });
    }

    // endregion

    // region Extension

    private static ResourceFilter grade(String grade) {
        return new ResourceFilter(null, null, null, null, null, null, Map.of("grade", grade));
    }

    private void rate() {
        entityManager.persist(new DeviceRating(plc2, 1));
        entityManager.persist(new DeviceRating(plc10, 5));
        entityManager.persist(new DeviceRating(ipc, null));
        entityManager.flush();
    }

    @Test
    void extensionSortsAndPutsUnknownLast() {
        rate();

        // ipc has no stars, bobs has no row
        assertThat(find(ResourceFilter.ALL, "stars", SortDirection.desc, ADMIN)).containsExactly(plc10, plc2, bobs, ipc);
        assertThat(find(ResourceFilter.ALL, "stars", SortDirection.asc, ADMIN)).containsExactly(plc2, plc10, bobs, ipc);
        assertThat(service.query(ResourceFilter.ALL, "stars", SortDirection.desc, 1, 2, ADMIN).items())
                .extracting(ResourceQueryItem::getId).containsExactly(bobs, ipc);
    }

    @Test
    void extensionFiltersPagesIdsAndBulk() {
        rate();

        assertThat(find(grade("GOOD"), ALICE)).containsExactly(plc10);
        assertThat(service.query(grade("UNRATED"), "ip", SortDirection.asc, 0, 1, ADMIN).total()).isEqualTo(2);
        assertThat(service.ids(grade("UNRATED"), ADMIN).ids()).containsExactlyInAnyOrder(ipc, bobs);
        assertThat(find(new ResourceFilter("plc", site.getId(), null, null, null, null, Map.of("grade", "BAD")), ALICE))
                .containsExactly(plc2);
        assertThat(service.setLocation(new BulkLocationRequest(null, grade("GOOD"), null), ALICE).changed()).isEqualTo(1);
    }

    @Test
    void extensionDoesNotWidenTheAccess() {
        rate();

        assertThat(find(grade("UNRATED"), ALICE)).containsExactly(ipc);
        assertThat(service.ids(grade("UNRATED"), BOB).ids()).containsExactly(bobs);
        assertThat(find(grade("GOOD"), BOB)).isEmpty();
        assertThat(find(grade("GOOD"), NOBODY)).isEmpty();
        assertThat(find(ResourceFilter.ALL, "stars", SortDirection.desc, BOB)).containsExactly(bobs);
        assertThat(service.facets(ResourceFilter.ALL, BOB).extensions().get("grade")).containsExactly(
                new ResourceFacets.ValueCount("GOOD", 0), new ResourceFacets.ValueCount("BAD", 0),
                new ResourceFacets.ValueCount("UNRATED", 1));
    }

    @Test
    void extensionFacetIgnoresOnlyItsOwnFilter() {
        rate();

        var facets = service.facets(new ResourceFilter(null, null, "PLC X", null, null, null, Map.of("grade", "GOOD")), ALICE);

        assertThat(facets.extensions().get("grade")).containsExactly(new ResourceFacets.ValueCount("GOOD", 1),
                new ResourceFacets.ValueCount("BAD", 1), new ResourceFacets.ValueCount("UNRATED", 0));
        assertThat(facets.manufacturers()).containsExactly(new ResourceFacets.ValueCount("Acme", 1));
        assertThat(facets.products()).containsExactly(new ResourceFacets.ValueCount("PLC X", 1));
        assertThat(facets.capabilities()).containsExactly(new ResourceFacets.IdCount(DOCKER, 1));
    }

    @Test
    void unknownExtensionValuesAreRejected() {
        for (var extensions : List.of(Map.of("grade", "' OR 1=1 --"), Map.of("other", "GOOD"))) {
            var filter = new ResourceFilter(null, null, null, null, null, null, extensions);
            assertThatThrownBy(() -> service.ids(filter, ALICE)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
        }
        assertThatThrownBy(() -> find(ResourceFilter.ALL, "r.uuid; --", SortDirection.asc, ALICE))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
    }

    // endregion

    // region Bulk

    @Test
    void bulkByIdsChangesOnlyAccessibleDevices() {
        var unknown = UUID.randomUUID();

        var result = service.setLocation(new BulkLocationRequest(List.of(plc2, plc10, bobs, unknown, plc2), null, site.getId()), ALICE);

        assertThat(result.changed()).isEqualTo(1);
        assertThat(result.skipped()).containsExactlyInAnyOrder(
                new BulkResult.Skipped(plc10, BulkResult.BulkSkipReason.UNCHANGED),
                new BulkResult.Skipped(bobs, BulkResult.BulkSkipReason.NOT_FOUND),
                new BulkResult.Skipped(unknown, BulkResult.BulkSkipReason.NOT_FOUND));
        entityManager.clear();
        assertThat(entityManager.find(BasicResource.class, plc2).getLocationId()).isEqualTo(site.getId());
        assertThat(entityManager.find(BasicResource.class, bobs).getLocationId()).isEqualTo(otherSite.getId());
    }

    @Test
    void bulkByFilterRemovesTheLocation() {
        // The filter is about the property that changes: all matches of the start must be handled
        var result = service.setLocation(new BulkLocationRequest(null, at(site), null), ALICE);

        assertThat(result).isEqualTo(new BulkResult(2, List.of()));
        assertThat(find(state(ResourceState.NO_LOCATION), ALICE)).containsExactly(ipc, plc2, plc10);
    }

    @Test
    void readOrOperateAccessIsNotEnoughForBulk() {
        accessControl.createSingleObjectPolicy("read", "/a", AccessControlObjectType.RESOURCE, bobs, AccessLevel.OPERATE);
        entityManager.flush();

        assertThat(service.setLocation(new BulkLocationRequest(List.of(bobs), null, null), ALICE).changed()).isZero();
        assertThat(service.setLocation(new BulkLocationRequest(null, ResourceFilter.ALL, otherSite.getId()), ALICE).changed()).isEqualTo(3);
    }

    @Test
    void invalidBulkRequestsAreRejected() {
        for (var request : List.of(new BulkLocationRequest(null, null, null),
                new BulkLocationRequest(List.of(), ResourceFilter.ALL, null),
                new BulkLocationRequest(List.of(plc2), null, UUID.randomUUID()))) {
            assertThatThrownBy(() -> service.setLocation(request, ALICE)).isInstanceOf(ResponseStatusException.class);
        }
    }

    // endregion

    // region Locations

    @Test
    void renameKeepsParentAndLevel() throws Exception {
        locations.addLocation(new Location(hall.getId(), "Hall B"));

        assertThat(locations.getLocationById(hall.getId()))
                .isEqualTo(new Location(hall.getId(), "Hall B", site.getId(), LocationLevel.AREA));
    }

    @Test
    void cyclesAndUnknownParentsAreRejected() {
        for (var parent : List.of(site.getId(), hall.getId(), line.getId())) {
            assertThatThrownBy(() -> locations.addOrUpdateLocation(site.getId(), "Plant 1", p -> parent, l -> l))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        }
        assertThatThrownBy(() -> locations.addOrUpdateLocation(site.getId(), "Plant 1", p -> UUID.randomUUID(), l -> l))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
    }

    @Test
    void namesAreUniquePerParent() {
        location("Hall A", otherSite, null);
        assertThatThrownBy(() -> location("Hall A", site, null)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(() -> location("Plant 1", null, null)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(() -> location(" ", null, null)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
    }

    @Test
    void locationsInUseCannotBeDeleted() {
        assertThatThrownBy(() -> locations.deleteLocation(hall.getId())).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(() -> locations.deleteLocation(line.getId())).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");

        service.setLocation(new BulkLocationRequest(List.of(plc2), null, null), ALICE);
        locations.deleteLocation(line.getId());
        locations.deleteLocation(hall.getId());

        assertThat(locations.getLocations()).extracting(Location::getName).containsExactlyInAnyOrder("Plant 1", "Plant 2");
        assertThat(locations.getSubtreeIds(site.getId())).containsExactly(site.getId());
    }

    // endregion
}
