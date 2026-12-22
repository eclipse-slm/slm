package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Collection;
import java.util.Set;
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

    record ChangeControlCheckRequest(Set<UUID> resourceIds) {
    }

    record ChangeControlCheckResponse(Set<UUID> underChangeControl) {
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
        var answer = this.restClient.get()
                .uri("/change-management/resources/{resourceId}", resourceId)
                .header(HttpHeaders.AUTHORIZATION, ServiceAccountToken.authorizationOf(this.keycloakServiceClient))
                .retrieve()
                .body(ResourceChangeControl.class);
        if (answer == null) {
            throw new IllegalStateException("Empty answer of the service management for resource [" + resourceId + "]");
        }
        return answer.enabled();
    }

    @Override
    public Set<UUID> underChangeControl(Collection<UUID> resourceIds) {
        if (resourceIds.isEmpty()) {
            return Set.of();
        }
        var answer = this.restClient.post()
                .uri("/change-management/resources/checks")
                .header(HttpHeaders.AUTHORIZATION, ServiceAccountToken.authorizationOf(this.keycloakServiceClient))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ChangeControlCheckRequest(Set.copyOf(resourceIds)))
                .retrieve()
                .body(ChangeControlCheckResponse.class);
        if (answer == null || answer.underChangeControl() == null) {
            throw new IllegalStateException("Empty answer of the service management for the change control of resources");
        }
        return answer.underChangeControl();
    }
}
