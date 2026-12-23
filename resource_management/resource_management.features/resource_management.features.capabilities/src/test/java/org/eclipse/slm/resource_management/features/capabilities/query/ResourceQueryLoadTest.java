package org.eclipse.slm.resource_management.features.capabilities.query;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.query.BulkLocationRequest;
import org.eclipse.slm.resource_management.common.resources.query.ResourceFilter;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryService;
import org.eclipse.slm.resource_management.common.resources.query.ResourceState;
import org.eclipse.slm.resource_management.common.resources.query.SortDirection;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Times and number of statements with {@value #DEVICES} devices, each with its own policies as in a real installation. */
@DataJpaTest(properties = {
        "spring.jpa.show-sql=false",
        "spring.datasource.url=jdbc:tc:mariadb:11.8:///load?TC_MY_CNF=mariadb-server-defaults&sslMode=disable"})
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ResourceQueryLoadTest {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceQueryLoadTest.class);

    static final int DEVICES = 12_000;

    /** The target is 300 ms on a normal machine; the limit leaves room for busy CI runners. */
    private static final long LIMIT_MS = 1500;

    @Autowired JdbcTemplate jdbc;
    @Autowired ResourceQueryService service;

    @Test
    void staysFastWithManyDevices() {
        var locations = this.insertDevices();
        assertThat(jdbc.queryForObject("SELECT @@innodb_buffer_pool_size", Long.class)).isEqualTo(128L * 1024 * 1024);
        jdbc.execute("ANALYZE TABLE basic_resource, resource_search_data, policy_objects, policy_subjects,"
                + " access_control_policy, capability_service_entity, remote_access, test_device_rating");

        var admin = new UserContext(Set.of(), true);
        var member = new UserContext(Set.of("/g/0", "/g/1", "/g/2", "/g/3"), false, "", false, "42");
        var site = new ResourceFilter(null, locations.get(0), null, null, null, null);
        for (var user : List.of(admin, member)) {
            var name = user.isAdmin() ? "admin" : "group member";
            measure(name + ": first page", 5, () -> page(ResourceFilter.ALL, "hostname", 0, user));
            measure(name + ": last page by location", 5, () -> page(ResourceFilter.ALL, "location", 190, user));
            measure(name + ": text search", 5, () -> page(new ResourceFilter("plc-77", null, null, null, null, null), "ip", 0, user));
            measure(name + ": site and state", 6, () -> page(new ResourceFilter(null, locations.get(0), null, null, null,
                    ResourceState.UPDATE_AVAILABLE), "product", 0, user));
            measure(name + ": sorted by an extension", 5, () -> page(ResourceFilter.ALL, "stars", 0, user));
            measure(name + ": filtered by an extension", 5, () -> page(new ResourceFilter(null, null, null, null, null, null,
                    Map.of("grade", "UNRATED")), "stars", 0, user));
            measure(name + ": facets", 2, () -> service.facets(ResourceFilter.ALL, user));
            measure(name + ": facets of a site", 4, () -> service.facets(site, user));
            measure(name + ": summary", 1, () -> service.summary(user));
            measure(name + ": ids", 1, () -> service.ids(ResourceFilter.ALL, user));
        }
        assertThat(service.summary(admin).total()).isEqualTo(DEVICES);
        assertThat(service.summary(member).total()).isEqualTo(DEVICES * 4 / 5);

        var start = System.nanoTime();
        var result = service.setLocation(new BulkLocationRequest(null, ResourceFilter.ALL, locations.get(1)), member);
        LOG.info("LOAD group member: set the location of {} devices: {} ms", result.changed(), (System.nanoTime() - start) / 1_000_000);
        assertThat(result.changed() + result.skipped().size()).isEqualTo(DEVICES * 4 / 5);
    }

    private Object page(ResourceFilter filter, String sort, int page, UserContext user) {
        return service.query(filter, sort, SortDirection.asc, page, 50, user);
    }

    private void measure(String what, int maxStatements, Supplier<Object> action) {
        action.get();
        var times = new long[5];
        var statements = 0;
        for (var i = 0; i < times.length; i++) {
            TestApplication.STATEMENTS.set(0);
            var start = System.nanoTime();
            action.get();
            times[i] = (System.nanoTime() - start) / 1_000_000;
            statements = TestApplication.STATEMENTS.get();
        }
        Arrays.sort(times);
        LOG.info("LOAD {}: median {} ms, max {} ms, {} statements", what, times[2], times[4], statements);
        assertThat(times[2]).as(what).isLessThan(LIMIT_MS);
        assertThat(statements).as("statements of " + what).isLessThanOrEqualTo(maxStatements);
    }

    /** @return ids of the locations, the first two are sites */
    private List<UUID> insertDevices() {
        var locations = new ArrayList<UUID>();
        var locationRows = new ArrayList<Object[]>();
        for (var i = 0; i < 2 + 10 + 100; i++) {
            var id = UUID.randomUUID();
            var parent = i < 2 ? null : i < 12 ? locations.get(i % 2) : locations.get(2 + i % 10);
            locations.add(id);
            locationRows.add(new Object[]{id.toString(), "Location " + i, parent == null ? null : parent.toString(),
                    i < 2 ? "SITE" : i < 12 ? "AREA" : "LINE"});
        }
        jdbc.batchUpdate("INSERT INTO location (uuid, name, parent_id, level) VALUES (?, ?, ?, ?)", locationRows);

        var capabilities = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var devices = new ArrayList<Object[]>();
        var searchData = new ArrayList<Object[]>();
        var ratings = new ArrayList<Object[]>();
        var policies = new ArrayList<Object[]>();
        var objects = new ArrayList<Object[]>();
        var subjects = new ArrayList<Object[]>();
        var services = new ArrayList<Object[]>();
        var remoteAccesses = new ArrayList<Object[]>();
        for (var i = 0; i < DEVICES; i++) {
            var id = UUID.randomUUID().toString();
            devices.add(new Object[]{id, "asset-" + i, i % 20 == 0 ? null : locations.get(12 + i % 100).toString(),
                    "10." + i / 65536 + "." + i / 256 % 256 + "." + i % 256, "plc-" + i, "1." + i % 7});
            searchData.add(new Object[]{id, "Product " + i % 40, "Manufacturer " + i % 12, i % 7 < 3 ? "1.6" : null});
            if (i % 3 != 0) {
                ratings.add(new Object[]{id, i % 6});
            }
            this.addPolicy("RESOURCE", id, "/g/" + i % 5, policies, objects, subjects);
            var remoteAccess = UUID.randomUUID().toString();
            remoteAccesses.add(new Object[]{remoteAccess, id, UUID.randomUUID().toString()});
            this.addPolicy("REMOTE_ACCESS", remoteAccess, "/g/" + i % 5, policies, objects, subjects);
            for (var c = 0; c < i % 4; c++) {
                var service = UUID.randomUUID().toString();
                services.add(new Object[]{service, id, capabilities.get(c).toString()});
                this.addPolicy("CAPABILITY_SERVICE", service, "/g/" + i % 5, policies, objects, subjects);
            }
        }
        this.insert("INSERT INTO basic_resource (uuid, asset_id, location_id, ip, hostname, firmware_version) VALUES (?, ?, ?, ?, ?, ?)", devices);
        this.insert("INSERT INTO resource_search_data (resource_id, product, manufacturer, available_firmware_version) VALUES (?, ?, ?, ?)", searchData);
        this.insert("INSERT INTO test_device_rating (resource_id, stars) VALUES (?, ?)", ratings);
        this.insert("INSERT INTO access_control_policy (uuid, name, description, access_level) VALUES (?, ?, '', 'OWNER')", policies);
        this.insert("INSERT INTO policy_objects (policy_id, object_type, object_id) VALUES (?, ?, ?)", objects);
        this.insert("INSERT INTO policy_subjects (policy_id, subject) VALUES (?, ?)", subjects);
        this.insert("INSERT INTO capability_service_entity (uuid, resource_id, capability_id, status, managed, service_class, custom_meta)"
                + " VALUES (?, ?, ?, 'READY', 0, 'DEVICE', '{}')", services);
        this.insert("INSERT INTO remote_access (uuid, resource_id, credential_id, connection_type, connection_port)"
                + " VALUES (?, ?, ?, 'ssh', 22)", remoteAccesses);
        return locations;
    }

    private void addPolicy(String type, String objectId, String group, List<Object[]> policies, List<Object[]> objects,
                           List<Object[]> subjects) {
        var policy = UUID.randomUUID().toString();
        policies.add(new Object[]{policy, type.toLowerCase() + "_" + objectId});
        objects.add(new Object[]{policy, type, objectId});
        subjects.add(new Object[]{policy, group});
    }

    /** Multi-row inserts: single ones would take minutes. */
    private void insert(String sql, List<Object[]> rows) {
        var values = sql.indexOf("VALUES ") + "VALUES ".length();
        var row = sql.substring(values);
        for (var start = 0; start < rows.size(); start += 500) {
            var batch = rows.subList(start, Math.min(start + 500, rows.size()));
            jdbc.update(sql.substring(0, values) + String.join(", ", java.util.Collections.nCopies(batch.size(), row)),
                    batch.stream().flatMap(Arrays::stream).toArray());
        }
    }
}
