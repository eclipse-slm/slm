package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Set;
import java.util.stream.Collectors;

/** The authenticated caller as the change management sees it: realm roles, groups, agent or person. */
record Caller(JwtAuthenticationToken jwt, String subject, String name, Set<String> roles, Set<String> groups) {

    static Caller of(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw new AccessDeniedException("Change requests need a user or agent token");
        }
        var roles = jwt.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring("ROLE_".length()))
                .collect(Collectors.toSet());
        var token = jwt.getToken();
        var name = firstNonBlank(token.getClaimAsString("preferred_username"), token.getClaimAsString("azp"),
                token.getSubject());
        return new Caller(jwt, token.getSubject(), name, roles, KeycloakTokenUtil.getGroups(jwt));
    }

    static Caller current() {
        return of(SecurityContextHolder.getContext().getAuthentication());
    }

    /**
     * Agents and other non-persons: the role slm-agent or slm-device, a Keycloak service account (client credentials),
     * or a token of a configured agent client ({@link SlmOperatorAccess#isAgentClient}). They may
     * propose changes, but never approve, review or execute them, and the approval rules of a risk class never
     * approve their changes automatically (only an approval policy can).
     */
    boolean isAgent() {
        return roles.contains(ChangeManagementRoles.AGENT) || roles.contains(ChangeManagementRoles.DEVICE)
                || isServiceAccount() || SlmOperatorAccess.isAgentClient(jwt);
    }

    boolean isServiceAccount() {
        return name != null && name.startsWith("service-account-");
    }

    boolean isAdmin() {
        return roles.contains(ChangeManagementRoles.ADMIN);
    }

    /**
     * Whether the caller may read the rules of the change control (approvers and automatic approval of the risk
     * classes, global settings): persons with slm-admin, slm-operator or slm-approver; never agents or devices, which
     * could align their proposals with the rules.
     */
    boolean mayReadChangeControlRules() {
        return !isAgent() && (isAdmin() || isOperator() || roles.contains(ChangeManagementRoles.APPROVER));
    }

    /** A service of the SLM itself. */
    boolean isSystem() {
        return roles.contains("slm-system");
    }

    boolean isOperator() {
        return roles.contains(ChangeManagementRoles.OPERATOR);
    }

    String token() {
        return KeycloakTokenUtil.getToken(jwt);
    }

    Requester asRequester() {
        return new Requester(subject, name, isAgent() ? RequesterType.AGENT : RequesterType.HUMAN);
    }

    private static String firstNonBlank(String... values) {
        for (var value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
