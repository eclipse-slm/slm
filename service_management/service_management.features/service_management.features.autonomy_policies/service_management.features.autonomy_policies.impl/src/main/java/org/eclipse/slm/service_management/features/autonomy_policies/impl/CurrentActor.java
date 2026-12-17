package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Who is acting, and whether the actor may approve or revoke a policy or raise autonomy: an SLM admin or an approver
 * of the highest risk class the policy approves automatically, signed in as a person. Never via API key and never an
 * agent (same notion of agent as the change requests: role slm-agent or slm-device, service account, agent client).
 */
@Component
public class CurrentActor {

    static final String SYSTEM = "system";

    private final ObjectProvider<ApproverResolver> approverResolver;

    private final ObjectProvider<AgentRecognizer> agentRecognizer;

    public CurrentActor(ObjectProvider<ApproverResolver> approverResolver,
                        ObjectProvider<AgentRecognizer> agentRecognizer) {
        this.approverResolver = approverResolver;
        this.agentRecognizer = agentRecognizer;
    }

    /**
     * Id recorded as actor (audit log, createdBy, changedBy): the Keycloak user id of a person; for a device bound to a
     * service instance its client id {@code slm-service-<serviceInstanceId>}, so that the audit log shows which
     * instance acted (the subject of a service account is an opaque user id).
     */
    public String id() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return SYSTEM;
        }
        var boundInstance = DeviceIdentity.boundServiceInstanceId(authentication);
        if (boundInstance.isPresent()) {
            return DeviceIdentity.clientId(boundInstance.get());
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

    /** A signed-in SLM admin (not via API key, not an agent), e.g. to switch the global autonomy level on again. */
    public boolean isAdminPerson() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && !isAgent() && !hasAuthority(authentication, "API_KEY")
                && hasAuthority(authentication, "ROLE_slm-admin");
    }

    /**
     * Agents may lower autonomy (safe direction) but not write, approve or revoke policies. Uses the agent notion of
     * the change requests if present; otherwise the roles slm-agent and slm-device.
     */
    public boolean isAgent() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return false;
        }
        var recognizer = agentRecognizer.getIfAvailable();
        if (recognizer != null) {
            return recognizer.isAgent(authentication);
        }
        return hasAuthority(authentication, "ROLE_" + ChangeManagementRoles.AGENT, "ROLE_" + ChangeManagementRoles.DEVICE);
    }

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
