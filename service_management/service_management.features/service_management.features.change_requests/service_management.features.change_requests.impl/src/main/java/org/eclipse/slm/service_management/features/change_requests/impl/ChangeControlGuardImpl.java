package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestRequiredException;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Inside the execution of a change request: the operation must match its target. Outside: the caller needs the role
 * {@code slm-operator} (API keys and internal calls without authentication pass), and on a resource under change control every
 * operation that needs approval is refused (409). Rollbacks are never refused for change control.
 */
@Component
public class ChangeControlGuardImpl implements ChangeControlGuard {

    private final ChangeControlService changeControlService;

    public ChangeControlGuardImpl(ChangeControlService changeControlService) {
        this.changeControlService = changeControlService;
    }

    @Override
    public void check(ServiceOperation operation) {
        var execution = ChangeRequestExecutionScope.current();
        if (execution.isPresent()) {
            var e = execution.get();
            // strict: only exactly the affected targets of the change request
            var resourceMatches = operation.resourceId() != null && e.resourceIds().contains(operation.resourceId());
            var instanceMatches = operation.action() == ChangeRequestAction.DEPLOY
                    || (operation.serviceInstanceId() != null
                        && e.serviceInstanceIds().contains(operation.serviceInstanceId()));
            if (!resourceMatches || !instanceMatches) {
                throw new ChangeRequestRequiredException("Operation " + operation.action() + " on resource ["
                        + operation.resourceId() + "] does not match the targets of change request ["
                        + e.changeRequestId() + "]");
            }
            return;
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // No authentication: an internal call of the service management itself (e.g. an automatic rollback)
        var internal = authentication == null;
        var authorities = authorities(authentication);
        var apiKey = authorities.contains("API_KEY");
        // deny wins: agents and devices never start jobs themselves, whatever other roles they have (devices get
        // slm-operator through the default role)
        if (authorities.contains("ROLE_" + ChangeManagementRoles.AGENT)
                || authorities.contains("ROLE_" + ChangeManagementRoles.DEVICE)
                || AgentClients.isAgentClient(authentication)) {
            throw new AccessDeniedException("Agents and devices cannot start " + operation.action()
                    + " themselves, they propose a change request");
        }
        if (!internal && !apiKey && !authorities.contains("ROLE_" + ChangeManagementRoles.OPERATOR)) {
            throw new AccessDeniedException("Starting " + operation.action() + " needs the role "
                    + ChangeManagementRoles.OPERATOR + " (agents propose a change request instead)");
        }
        if (operation.action().requiresApproval()
                && this.changeControlService.isUnderChangeControl(operation.resourceId())) {
            throw new ChangeRequestRequiredException("Resource [" + operation.resourceId() + "] is under change "
                    + "control: " + operation.action() + " needs an approved change request");
        }
    }

    private static Set<String> authorities(Authentication authentication) {
        if (authentication == null) {
            return Set.of();
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
