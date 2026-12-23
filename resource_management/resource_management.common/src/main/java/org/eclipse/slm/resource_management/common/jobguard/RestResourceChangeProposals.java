package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.Set;
import java.util.UUID;

/** {@code POST /change-requests} of the service management, with the resource management's own service account. */
@Component
public class RestResourceChangeProposals implements ResourceChangeProposals {

    /** Answers that stay the same when asked again; others (e.g. 401 while Keycloak restarts) may change. */
    private static final Set<HttpStatus> REFUSED = Set.of(HttpStatus.BAD_REQUEST, HttpStatus.FORBIDDEN,
            HttpStatus.NOT_FOUND, HttpStatus.CONFLICT);

    record Proposal(String title, String description, String action, String targetRef) {
    }

    record ChangeRequest(UUID id) {
    }

    private final RestClient restClient;

    private final KeycloakServiceClient keycloakServiceClient;

    public RestResourceChangeProposals(
            @Value("${service-management.url:http://localhost:9020/service-management}") String serviceManagementUrl,
            KeycloakServiceClient keycloakServiceClient) {
        this.restClient = ServiceManagementRequests.restClient(serviceManagementUrl);
        this.keycloakServiceClient = keycloakServiceClient;
    }

    @Override
    public UUID propose(ResourceChangePlan plan, String reason) {
        var action = plan.kind() == ResourceJobKind.FIRMWARE_UPDATE ? "FIRMWARE_UPDATE" : "RESOURCE_JOB";
        ChangeRequest answer;
        try {
            answer = this.restClient.post()
                    .uri("/change-requests")
                    .header(HttpHeaders.AUTHORIZATION, ServiceAccountToken.authorizationOf(this.keycloakServiceClient))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new Proposal(plan.title(), reason, action,
                            ResourceChangePlan.targetRefOf(plan.type(), plan.id())))
                    .retrieve()
                    .body(ChangeRequest.class);
        } catch (HttpClientErrorException e) {
            if (REFUSED.contains(HttpStatus.resolve(e.getStatusCode().value()))) {
                throw new ProposalRefusedException("The service management refused the change request ("
                        + e.getStatusCode() + ")");
            }
            throw e;
        }
        if (answer == null || answer.id() == null) {
            throw new IllegalStateException("Empty answer of the service management for the proposed change request");
        }
        return answer.id();
    }
}
