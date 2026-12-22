package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.net.ssl.SSLException;
import java.util.UUID;

/**
 * {@code GET /change-management/resource-changes/{changeRequestId}} of the service management, with the resource
 * management's own service-account token.
 */
@Component
public class RestResourceChangeApprovals implements ResourceChangeApprovals {

    /** Answer of the service management. */
    record ResourceChangeApproval(UUID changeRequestId, String targetRef, String contentHash, boolean executing, boolean emergency) {
    }

    private final RestClient restClient;

    private final KeycloakServiceClient keycloakServiceClient;

    public RestResourceChangeApprovals(
            @Value("${service-management.url:http://localhost:9020/service-management}") String serviceManagementUrl,
            KeycloakServiceClient keycloakServiceClient) {
        this.restClient = RestClient.builder().baseUrl(serviceManagementUrl).build();
        this.keycloakServiceClient = keycloakServiceClient;
    }

    @Override
    public Approval approvalOf(UUID changeRequestId, String targetRef, String contentHash) {
        String token;
        try {
            token = this.keycloakServiceClient.getJwtAuthentication().getToken().getTokenValue();
        } catch (SSLException e) {
            throw new IllegalStateException("Failed to initialise TLS for the service account token request");
        }
        var answer = this.restClient.get()
                .uri("/change-management/resource-changes/{changeRequestId}", changeRequestId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(ResourceChangeApproval.class);
        if (answer == null) {
            throw new IllegalStateException("Empty answer of the service management for change request ["
                    + changeRequestId + "]");
        }
        return toApproval(answer, changeRequestId, targetRef, contentHash);
    }

    static Approval toApproval(ResourceChangeApproval answer, UUID changeRequestId, String targetRef,
                               String contentHash) {
        if (!answer.executing() || !changeRequestId.equals(answer.changeRequestId())
                || !targetRef.equals(answer.targetRef()) || contentHash == null
                || !contentHash.equals(answer.contentHash())) {
            return Approval.NONE;
        }
        return answer.emergency() ? Approval.EXECUTING_EMERGENCY : Approval.EXECUTING;
    }
}
