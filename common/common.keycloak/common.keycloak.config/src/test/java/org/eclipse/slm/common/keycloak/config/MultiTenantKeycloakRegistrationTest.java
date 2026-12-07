package org.eclipse.slm.common.keycloak.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class MultiTenantKeycloakRegistrationTest {

    @TempDir
    Path configDirectory;

    @Test
    void startsWithoutConsulWhenTheTenantsComeFromADirectory() {
        new ApplicationContextRunner()
                .withBean(MultiTenantKeycloakRegistration.class)
                .withPropertyValues(
                        "spring.application.name=test-service",
                        "keycloak.tenants.config-path=" + this.configDirectory.toAbsolutePath())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(MultiTenantKeycloakRegistration.class).getRealms()).isEmpty();
                });
    }
}
