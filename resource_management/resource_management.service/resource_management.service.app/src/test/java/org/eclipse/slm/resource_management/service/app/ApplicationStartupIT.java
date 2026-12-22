package org.eclipse.slm.resource_management.service.app;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.common.startup.test.StartupTest;
import org.eclipse.slm.common.startup.test.StartupTestSupport;
import org.eclipse.slm.common.startup.test.StartupTestSupport.Component;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the real {@link Application} (all beans of the service, JPA schema on MariaDB, RabbitMQ listener, Keycloak
 * realm from Consul). Only the clients of systems that are not part of the surroundings of the test are mocked. Fails
 * if the service cannot start, e.g. ambiguous constructors, missing beans, wrong wiring or a schema error.
 */
@StartupTest(classes = Application.class)
class ApplicationStartupIT {

    static final StartupTestSupport.Environment ENV = StartupTestSupport.start("resource_management",
            "resource-management", Component.DATABASE, Component.RABBITMQ);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ENV.register(registry);
    }

    /** Object store (SILO). */
    @MockitoBean MinioClient minioClient;
    @MockitoBean KeycloakServiceClient keycloakServiceClient;
    @MockitoBean KeycloakAdminClient keycloakAdminClient;
    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS) VaultClientFactory vaultClientFactory;

    @Autowired ApplicationContext context;

    @Test
    void applicationStarts() {
        assertThat(context.getBeanDefinitionCount()).isGreaterThan(100);
    }
}
