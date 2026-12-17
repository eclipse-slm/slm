package org.eclipse.slm.service_management.service.app.config;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.client.ServiceAccountTokenSuppliers;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Wiring for jobs in the ansible_service: the service management's own service-account token (client credentials,
 * cached) of the issuer of the user token is sent as X-Slm-Service-Authorization by
 * {@link org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter}.
 */
@Configuration
public class AnsibleServiceConfig {

    @Bean
    @Qualifier("serviceAccountTokenSuppliers")
    public Function<String, Supplier<String>> serviceAccountTokenSuppliers(KeycloakServiceClient keycloakServiceClient) {
        return new ServiceAccountTokenSuppliers(keycloakServiceClient);
    }

    /**
     * The service account of the service management as authentication for actions without a user (automatic
     * rollback after a failed post-deployment check): a fresh token on every call.
     */
    @Bean
    @Qualifier("systemAuthenticationSupplier")
    public Supplier<org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken> systemAuthenticationSupplier(
            KeycloakServiceClient keycloakServiceClient,
            org.eclipse.slm.common.keycloak.config.jwt.JwtAuthenticationConverter jwtAuthenticationConverter) {
        return () -> {
            try {
                // Through the converter of the service, so that the realm roles (e.g. slm-system) become authorities
                return jwtAuthenticationConverter.convert(keycloakServiceClient.getJwtAuthentication().getToken());
            } catch (javax.net.ssl.SSLException e) {
                throw new IllegalStateException("Failed to initialise TLS for service account token request");
            }
        };
    }
}
