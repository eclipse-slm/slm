package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestRequiredException;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;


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
            // and only what was approved: the action and the version of the change request
            if (!e.permits(operation.action())) {
                throw new ChangeRequestRequiredException("Operation " + operation.action() + " does not match the "
                        + "action " + e.action() + " of change request [" + e.changeRequestId() + "]");
            }
            if (!e.permitsVersion(operation.serviceOfferingVersionId())) {
                throw new ChangeRequestRequiredException("Operation " + operation.action() + " to version ["
                        + operation.serviceOfferingVersionId() + "] does not match the version of change request ["
                        + e.changeRequestId() + "]");
            }
            return;
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // No authentication: an internal call of the service management itself (e.g. an automatic rollback)
        if (authentication != null) {
            // the rule shared with the resource management: deny wins for agents, devices (which get slm-operator
            // through the default role) and agent clients; API keys pass; everybody else needs slm-operator
            switch (SlmOperatorAccess.decide(authentication)) {
                case AGENT_OR_DEVICE -> throw new AccessDeniedException("Agents and devices cannot start "
                        + operation.action() + " themselves, they propose a change request");
                case NOT_OPERATOR -> throw new AccessDeniedException("Starting " + operation.action()
                        + " needs the role " + ChangeManagementRoles.OPERATOR
                        + " (agents propose a change request instead)");
                case ALLOWED -> {
                }
            }
        }
        if (operation.action().requiresApproval()
                && this.changeControlService.isUnderChangeControl(operation.resourceId())) {
            throw new ChangeRequestRequiredException("Resource [" + operation.resourceId() + "] is under change "
                    + "control: " + operation.action() + " needs an approved change request");
        }
    }

}
