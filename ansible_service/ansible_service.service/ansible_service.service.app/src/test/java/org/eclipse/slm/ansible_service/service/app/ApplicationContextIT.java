package org.eclipse.slm.ansible_service.service.app;

import com.github.dockerjava.api.DockerClient;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRecovery;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRunner;
import org.eclipse.slm.ansible_service.service.app.jobs.JobService;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.parent.service.config.WebSecurityConfig;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Smoke test of the complete Spring context (application.yml + profile "test"): catches wiring errors such as
 * missing qualifiers, missing beans (e.g. TransactionOperations) or properties that do not bind.
 *
 * <p>External systems are replaced as follows:
 * <ul>
 *   <li>MariaDB: Testcontainer (real JPA/Hibernate schema creation).</li>
 *   <li>Consul: no agent; the "consul:" config import is ignored (see consul-offline.properties), discovery and
 *       registration are off;
 *       {@link ConsulClientFactory} is mocked because {@link MultiTenantKeycloakRegistration} would otherwise create a
 *       Consul admin client from it.</li>
 *   <li>Keycloak: {@link MultiTenantKeycloakRegistration} is mocked; its {@code @PostConstruct} reads the realm
 *       configuration from Consul KV. The mock returns no issuers, so every bearer token is rejected.</li>
 *   <li>Docker: {@link DockerClient} is mocked; {@code JobRecovery} only touches Docker for active jobs and the
 *       database is empty.</li>
 *   <li>RabbitMQ: the {@link ConnectionFactory} is mocked (no broker connection; the outbox publisher only sends when
 *       there are entries, and the database is empty).</li>
 *   <li>Vault: {@link VaultClientFactory} is mocked (clients are created per job only).</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "ansible-service.jobs.parallelism=2",
        "ansible-service.jobs.default-timeout-minutes=20",
        "ansible-service.jobs.default-image=quay.io/ansible/awx-ee:24.6.1",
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
@Testcontainers
class ApplicationContextIT {

    @Container
    static MariaDBContainer<?> db = new MariaDBContainer<>("mariadb:11.4");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", db::getJdbcUrl);
        r.add("spring.datasource.username", db::getUsername);
        r.add("spring.datasource.password", db::getPassword);
    }

    @MockBean DockerClient dockerClient;
    @MockBean ConnectionFactory rabbitConnectionFactory;
    @MockBean VaultClientFactory vaultClientFactory;
    @MockBean ConsulClientFactory consulClientFactory;
    @MockBean MultiTenantKeycloakRegistration keycloakRegistration;

    @Autowired ApplicationContext context;
    @Autowired MockMvc mockMvc;

    @Test
    void contextStartsWithAllJobBeans() {
        assertThat(context.getBean(JobRunner.class)).isNotNull();
        assertThat(context.getBean(JobService.class)).isNotNull();
        assertThat(context.getBean(JobRecovery.class)).isNotNull();
        assertThat(context.getBean(CallerVerifier.class)).isNotNull();
        assertThat(context.getBean(WebSecurityConfig.class)).isNotNull();
        assertThat(context.getBean("ansibleJobExecutor", TaskExecutor.class)).isNotNull();
        assertThat(context.getBean("ansibleResumeExecutor", TaskExecutor.class)).isNotNull();
    }

    @Test
    void applicationYmlBindsSecurityAndJobLimits() {
        var properties = context.getBean(AnsibleServiceProperties.class);
        assertThat(properties.jobs().parallelism()).isEqualTo(2);
        assertThat(properties.jobs().maxQueued()).isEqualTo(100);
        assertThat(properties.jobs().allowedImagePrefixes())
                .containsExactly("quay.io/ansible/awx-ee", "ghcr.io/eclipse-slm/");
        assertThat(properties.security().allowedCallers()).hasSize(2);
        assertThat(properties.security().systemCallers()).singleElement()
                .satisfies(c -> assertThat(c.clientId()).isEqualTo("resource-management"));
    }

    @Test
    void jobsWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/jobs")).andExpect(status().isUnauthorized());
    }

    @Test
    void jobsWithUntrustedTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/jobs").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }
}
