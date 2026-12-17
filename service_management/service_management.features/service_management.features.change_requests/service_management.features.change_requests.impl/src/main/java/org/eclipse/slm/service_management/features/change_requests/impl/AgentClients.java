package org.eclipse.slm.service_management.features.change_requests.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OAuth clients through which agents act (property {@code change-management.agent-clients}, environment variable
 * {@code CHANGE_MANAGEMENT_AGENT_CLIENTS}, comma separated, default none). A token whose authorized party ({@code azp})
 * is one of them counts as an agent even if it carries the roles of a person, e.g. a token that an agent gateway got
 * by token exchange on behalf of a user.
 */
@Component
class AgentClients {

    private static volatile Set<String> clients = Set.of();

    AgentClients(@Value("${change-management.agent-clients:}") List<String> configured) {
        configure(configured);
    }

    static void configure(List<String> configured) {
        clients = configured == null ? Set.of() : configured.stream()
                .map(String::trim)
                .filter(client -> !client.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    static boolean isAgentClient(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            return false;
        }
        var azp = jwt.getToken().getClaimAsString("azp");
        return azp != null && clients.contains(azp);
    }
}
