package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Who is acting, and whether the actor may approve a policy or raise autonomy: an approver of the highest risk class
 * the policy approves automatically (approvers per risk class of the change requests), an SLM admin or an API key.
 * Agents never.
 */
@Component
public class CurrentActor {

    static final String SYSTEM = "system";

    private final ObjectProvider<ApproverResolver> approverResolver;

    public CurrentActor(ObjectProvider<ApproverResolver> approverResolver) {
        this.approverResolver = approverResolver;
    }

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
     * Approving a policy or raising autonomy is a decision of a person: an approver of the highest risk class the
     * policy approves automatically, or an SLM admin. Not via API key (all key callers are one actor, the four-eyes
     * principle could not be enforced) and never by an agent.
     */
    public boolean mayApprovePolicies(int maxRiskClass) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || isAgent() || hasAuthority(authentication, "API_KEY")) {
            return false;
        }
        if (hasAuthority(authentication, "ROLE_slm-admin")) {
            return true;
        }
        var resolver = approverResolver.getIfAvailable();
        return resolver != null && resolver.canApprove(maxRiskClass, authentication);
    }

    /** Agents may lower autonomy (safe direction) but not write policies. */
    public boolean isAgent() {
        return hasAuthority(SecurityContextHolder.getContext().getAuthentication(), "ROLE_" + AGENT_ROLE);
    }

    static final String AGENT_ROLE = ChangeManagementRoles.AGENT;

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
