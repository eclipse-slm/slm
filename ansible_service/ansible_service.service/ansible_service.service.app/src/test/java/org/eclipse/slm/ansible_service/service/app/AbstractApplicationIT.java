package org.eclipse.slm.ansible_service.service.app;

import com.github.dockerjava.api.DockerClient;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * Shared setup of the tests that start the complete Spring context (application.yml + profile "test"). All subclasses
 * use the same configuration and therefore share one cached Spring context and one MariaDB container.
 *
 * <p>External systems are replaced as follows:
 * <ul>
 *   <li>MariaDB: Testcontainer (real JPA/Hibernate schema creation), started once per JVM (singleton container;
 *       removed by Ryuk) so the cached Spring context always points at a running database.</li>
 *   <li>Consul: no agent; the "consul:" config import is ignored (see consul-offline.properties), discovery and
 *       registration are off;
 *       {@link ConsulClientFactory} is mocked because {@link MultiTenantKeycloakRegistration} would otherwise create a
 *       Consul admin client from it.</li>
 *   <li>Keycloak: {@link MultiTenantKeycloakRegistration} is mocked; its {@code @PostConstruct} reads the realm
 *       configuration from Consul KV. The mock returns no issuers, so every bearer token is rejected. Authenticated
 *       requests use the {@code jwt()} post-processor of spring-security-test instead.</li>
 *   <li>Docker: {@link DockerClient} is mocked; {@code JobRecovery} only touches Docker for active jobs and the
 *       database is empty at startup.</li>
 *   <li>RabbitMQ: the {@link ConnectionFactory} is mocked (no broker connection; the outbox publisher only sends when
 *       there are entries).</li>
 *   <li>Vault: {@link VaultClientFactory} is mocked (clients are created per job only).</li>
 *   <li>Resource management: not discoverable (no Consul), so execution targets cannot be resolved.</li>
 * </ul>
 * {@link CallerVerifier} is a spy that behaves like the real bean unless a test stubs it (Keycloak cannot issue the
 * service token it verifies); spies are reset after each test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "ansible-service.jobs.parallelism=2",
        "ansible-service.jobs.default-timeout-minutes=20",
        "ansible-service.jobs.default-image=ghcr.io/eclipse-slm/ansible-ee-base:test",
        "ansible-service.jobs.default-cpus=1.0",
        "ansible-service.jobs.default-memory-mb=1024",
        "ansible-service.jobs.container-uid=1000",
        "ansible-service.jobs.container-gid=0",
        "ansible-service.jobs.repo-cache-dir=${java.io.tmpdir}/ansible-service-it/repos",
        "ansible-service.docker.host=tcp://localhost:2375",
        "ansible-service.docker.job-network=slm-jobs",
        "ansible-service.security.admin-role=slm-admin",
        "ansible-service.security.audience=ansible-service",
        "keycloak.tenants.config-path=consul:keycloak",
        "consul.url=http://localhost:8500",
        "consul.acl-token=unused",
        "consul.datacenter=fabos",
        "vault.url=http://localhost:8200",
        "vault.authentication=TOKEN",
        "vault.token=unused"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(locations = "classpath:consul-offline.properties")
abstract class AbstractApplicationIT {

    static final MariaDBContainer DB = new MariaDBContainer("mariadb:11.4");

    static {
        DB.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DB::getJdbcUrl);
        r.add("spring.datasource.username", DB::getUsername);
        r.add("spring.datasource.password", DB::getPassword);
    }

    @MockitoBean DockerClient dockerClient;
    @MockitoBean ConnectionFactory rabbitConnectionFactory;
    @MockitoBean VaultClientFactory vaultClientFactory;
    @MockitoBean ConsulClientFactory consulClientFactory;
    @MockitoBean MultiTenantKeycloakRegistration keycloakRegistration;
    @MockitoSpyBean CallerVerifier callerVerifier;
}
