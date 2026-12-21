package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The client an operation came through ("via" in the change log): for the execution of a change request the client
 * the change request was made with (e.g. ui, an agent gateway), not the SLM's own client whose token runs the job;
 * otherwise the authorized party (azp) of the caller's token.
 */
public final class RequestChannel {

    private RequestChannel() {
    }

    public static String of(JwtAuthenticationToken jwtAuthenticationToken) {
        var ofChangeRequest = ChangeRequestExecutionScope.current()
                .map(ChangeRequestExecutionScope.Execution::requestedVia)
                .filter(via -> !via.isBlank());
        if (ofChangeRequest.isPresent()) {
            return ofChangeRequest.get();
        }
        return jwtAuthenticationToken == null ? null : jwtAuthenticationToken.getToken().getClaimAsString("azp");
    }
}
