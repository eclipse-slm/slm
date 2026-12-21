package org.eclipse.slm.resource_management.service.app;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.mariadb.MariaDBContainer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the real {@link Application} (all beans of the service, real JPA schema on MariaDB, real RabbitMQ listener).
 * Only the clients of the systems outside of the service (Keycloak, Vault, Consul) are mocked. Catches a service that
 * cannot start (ambiguous constructors, missing beans, wrong wiring, schema errors).
 */
// The application.yml of the service itself is used (the test resources contain another one that would shadow it on the
// classpath), see SERVICE_CONFIG
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.location=file:target/startup-it/application.yml", "spring.cloud.consul.enabled=false", "spring.cloud.consul.config.enabled=false",
                "spring.cloud.consul.discovery.enabled=false", "spring.cloud.discovery.enabled=false"})
class ApplicationStartupIT {

    static final MariaDBContainer MARIADB = new MariaDBContainer("mariadb:11.8");
    static final GenericContainer<?> RABBITMQ = new GenericContainer<>("rabbitmq:4-alpine")
            .withExposedPorts(5672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    /** The filtered application.yml of the service without the import of the configuration from Consul. */
    static {
        try {
            var config = java.nio.file.Path.of("target/startup-it/application.yml");
            java.nio.file.Files.createDirectories(config.getParent());
            java.nio.file.Files.writeString(config, java.nio.file.Files.readString(java.nio.file.Path.of("target/classes/application.yml"))
                    .replaceAll("(?m)^\\s*import: \"consul:\"\\s*$", ""));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static final GenericContainer<?> CONSUL = new GenericContainer<>("hashicorp/consul:2.1.1")
            .withExposedPorts(8500).waitingFor(Wait.forLogMessage(".*cluster leadership acquired.*", 1));

    static {
        MARIADB.start();
        RABBITMQ.start();
        CONSUL.start();
        putKeycloakConfig();
    }

    /** Client config of the realm in the Consul KV (as the installer provides it); Keycloak itself is not started. */
    static void putKeycloakConfig() {
        try {
            var config = "{\"realm\": \"fabos\", \"auth-server-url\": \"http://localhost:1/auth/\", \"ssl-required\": \"none\", "
                    + "\"resource\": \"resource-management\", \"credentials\": {\"secret\": \"secret\"}, \"confidential-port\": 0}";
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://" + CONSUL.getHost() + ":"
                    + CONSUL.getMappedPort(8500) + "/v1/kv/config/resource_management/keycloak"))
                    .PUT(java.net.http.HttpRequest.BodyPublishers.ofString(config)).build();
            var response = java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Consul KV put failed: " + response.statusCode());
            }
        } catch (java.io.IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> MARIADB.getJdbcUrl() + "?sslMode=disable");
        registry.add("spring.datasource.username", MARIADB::getUsername);
        registry.add("spring.datasource.password", MARIADB::getPassword);
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBITMQ.getMappedPort(5672));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "update");
        registry.add("consul.host", CONSUL::getHost);
        registry.add("consul.port", () -> CONSUL.getMappedPort(8500));
        registry.add("deployment.url", () -> "http://localhost");
    }

    @MockitoBean KeycloakServiceClient keycloakServiceClient;
    @MockitoBean KeycloakAdminClient keycloakAdminClient;
    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS) VaultClientFactory vaultClientFactory;

    @Autowired ApplicationContext context;

    @Test
    void applicationStarts() {
        assertThat(context.getBeanDefinitionCount()).isGreaterThan(100);
    }
}
