package org.eclipse.slm.resource_management.service.app.config;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.client.ServiceAccountTokenSupplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.function.Supplier;

/**
 * Wiring for jobs in the ansible_service: the resource management's own service-account token (client credentials,
 * cached) is sent as X-Slm-Service-Authorization by
 * {@link org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter}.
 */
@Configuration
public class AnsibleServiceConfig {

    @Bean
    @Qualifier("serviceAccountTokenSupplier")
    public Supplier<String> serviceAccountTokenSupplier(KeycloakServiceClient keycloakServiceClient) {
        return new ServiceAccountTokenSupplier(keycloakServiceClient);
    }
}
