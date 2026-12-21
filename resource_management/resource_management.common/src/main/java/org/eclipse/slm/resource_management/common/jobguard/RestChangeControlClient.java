package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.net.ssl.SSLException;
import java.util.UUID;

/**
 * {@code GET /change-management/resources/{id}} of the service management, with the resource management's own
 * service-account token (not the token of the caller, which may be an API key or lack read access).
 */
@Component
public class RestChangeControlClient implements ChangeControlClient {

    /** Answer of the service management. */
    record ResourceChangeControl(UUID resourceId, boolean enabled) {
    }

    private final RestClient restClient;

    private final KeycloakServiceClient keycloakServiceClient;

    public RestChangeControlClient(@Value("${service-management.url:http://localhost:9020/service-management}") String serviceManagementUrl,
                                   KeycloakServiceClient keycloakServiceClient) {
        this.restClient = RestClient.builder().baseUrl(serviceManagementUrl).build();
        this.keycloakServiceClient = keycloakServiceClient;
    }

    @Override
    public boolean isUnderChangeControl(UUID resourceId) {
        String token;
        try {
            token = this.keycloakServiceClient.getJwtAuthentication().getToken().getTokenValue();
        } catch (SSLException e) {
            throw new IllegalStateException("Failed to initialise TLS for the service account token request");
        }
        var answer = this.restClient.get()
                .uri("/change-management/resources/{resourceId}", resourceId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(ResourceChangeControl.class);
        if (answer == null) {
            throw new IllegalStateException("Empty answer of the service management for resource [" + resourceId + "]");
        }
        return answer.enabled();
    }
}
