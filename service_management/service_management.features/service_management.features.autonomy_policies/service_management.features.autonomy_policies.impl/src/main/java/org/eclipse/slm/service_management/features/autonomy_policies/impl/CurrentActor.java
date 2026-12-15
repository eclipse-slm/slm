package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Who is acting, and whether the actor may raise autonomy or approve policies. Until approvers per risk class exist
 * (change requests, [109]), these are SLM admins and API keys.
 */
@Component
public class CurrentActor {

    static final String SYSTEM = "system";

    public String id() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return SYSTEM;
        }
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return KeycloakTokenUtil.getUserUuid(jwt);
        }
        return authentication.getName();
    }

    /**
     * Approving a policy or raising autonomy is a decision of a person: SLM admins only (until approvers per risk class
     * exist). Not via API key (all key callers are one actor, the four-eyes principle could not be enforced) and never
     * by an agent.
     */
    public boolean mayApprovePolicies() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return !isAgent() && !hasAuthority(authentication, "API_KEY") && hasAuthority(authentication, "ROLE_slm-admin");
    }

    /** Agents may lower autonomy (safe direction) but not write policies. */
    public boolean isAgent() {
        return hasAuthority(SecurityContextHolder.getContext().getAuthentication(), "ROLE_" + AGENT_ROLE);
    }

    static final String AGENT_ROLE = "slm-agent";

    private static boolean hasAuthority(Authentication authentication, String... authorities) {
        if (authentication == null) {
            return false;
        }
        for (GrantedAuthority granted : authentication.getAuthorities()) {
            for (var authority : authorities) {
                if (authority.equals(granted.getAuthority())) {
                    return true;
                }
            }
        }
        return false;
    }
}
