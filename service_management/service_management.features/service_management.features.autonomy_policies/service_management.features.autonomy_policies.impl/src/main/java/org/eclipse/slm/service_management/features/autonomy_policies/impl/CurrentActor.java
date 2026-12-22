package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResourceReadAccess;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceReadAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.UUID;

/**
 * Who is acting, and whether the actor may approve or revoke a policy or raise autonomy: an SLM admin or an approver
 * of the highest risk class the policy approves automatically with read access to the targets of the policy (see
 * {@link #mayReadTargets}), signed in as a person. Never via API key and never an
 * agent (same notion of agent as the change requests: role slm-agent or slm-device, service account, agent client).
 */
@Component
public class CurrentActor {

    static final String SYSTEM = "system";

    private final ObjectProvider<ApproverResolver> approverResolver;

    private final ObjectProvider<AgentRecognizer> agentRecognizer;

    private final ObjectProvider<ResourceReadAccess> resourceReadAccess;

    private final ObjectProvider<ServiceInstanceReadAccess> serviceInstanceReadAccess;

    public CurrentActor(ObjectProvider<ApproverResolver> approverResolver,
                        ObjectProvider<AgentRecognizer> agentRecognizer,
                        ObjectProvider<ResourceReadAccess> resourceReadAccess,
                        ObjectProvider<ServiceInstanceReadAccess> serviceInstanceReadAccess) {
        this.approverResolver = approverResolver;
        this.agentRecognizer = agentRecognizer;
        this.resourceReadAccess = resourceReadAccess;
        this.serviceInstanceReadAccess = serviceInstanceReadAccess;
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

    /**
     * Whether the actor may read all given resources and service instances. False if there is no access check
     * available for one of them.
     */
    public boolean mayReadTargets(Collection<UUID> resourceIds, Collection<UUID> serviceInstanceIds) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return false;
        }
        if (!resourceIds.isEmpty()) {
            var resources = resourceReadAccess.getIfAvailable();
            if (resources == null || !resources.readable(resourceIds, authentication).containsAll(resourceIds)) {
                return false;
            }
        }
        if (serviceInstanceIds.isEmpty()) {
            return true;
        }
        var instances = serviceInstanceReadAccess.getIfAvailable();
        return instances != null && serviceInstanceIds.stream().allMatch(id -> instances.mayRead(id, authentication));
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
