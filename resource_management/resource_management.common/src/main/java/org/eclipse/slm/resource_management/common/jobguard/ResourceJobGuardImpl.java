package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.common.restserver.access.SlmRoles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** See {@link ResourceJobGuard}. */
@Component
public class ResourceJobGuardImpl implements ResourceJobGuard {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceJobGuardImpl.class);

    private final ChangeControlClient changeControlClient;

    public ResourceJobGuardImpl(ChangeControlClient changeControlClient) {
        this.changeControlClient = changeControlClient;
    }

    @Override
    public boolean needsApproval(ResourceOperation operation) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            // internal flow of the resource management (no request)
            return false;
        }
        var decision = SlmOperatorAccess.decide(authentication);
        var isDevice = authentication.getAuthorities().stream()
                .anyMatch(authority -> ("ROLE_" + SlmRoles.DEVICE).equals(authority.getAuthority()));
        if (decision == SlmOperatorAccess.Decision.NOT_OPERATOR || isDevice) {
            throw refused(decision, operation);
        }
        if (this.isAnyUnderChangeControl(operation)) {
            return true;
        }
        if (decision != SlmOperatorAccess.Decision.ALLOWED) {
            throw refused(decision, operation);
        }
        return false;
    }

    private boolean isAnyUnderChangeControl(ResourceOperation operation) {
        try {
            return !this.changeControlClient.underChangeControl(operation.resourceIds()).isEmpty();
        } catch (RuntimeException e) {
            LOG.warn("Cannot get the change control settings of resources {} from the service management ({}), {} is "
                    + "not started", operation.resourceIds(), e.getClass().getSimpleName(), operation.kind());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The service management did not answer "
                    + "whether the resources are under change control, try again later");
        }
    }

    private static AccessDeniedException refused(SlmOperatorAccess.Decision decision, ResourceOperation operation) {
        return new AccessDeniedException(decision == SlmOperatorAccess.Decision.NOT_OPERATOR
                ? "Starting " + operation.kind() + " needs the role slm-operator"
                : "Agents and devices cannot start " + operation.kind() + " themselves");
    }

    /** If the service management cannot answer, the resource counts as under change control. */
    @Override
    public void check(ResourceOperation operation) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            // internal flow of the resource management (no request)
            return;
        }
        var decision = SlmOperatorAccess.decide(authentication);
        if (decision != SlmOperatorAccess.Decision.ALLOWED) {
            throw refused(decision, operation);
        }
        if (!operation.kind().changesTarget()) {
            return;
        }
        for (var resourceId : operation.resourceIds()) {
            if (!this.isUnderChangeControl(resourceId)) {
                continue;
            }
            if (SlmOperatorAccess.isAdmin(authentication)) {
                LOG.warn("Admin [{}] does {} on resource [{}] under change control without a job", authentication.getName(), operation.kind(), resourceId);
                continue;
            }
            throw new ResourceUnderChangeControlException("Resource [" + resourceId + "] is under change control: "
                    + operation.kind() + " without a job is only allowed for admins");
        }
    }

    private boolean isUnderChangeControl(UUID resourceId) {
        try {
            return this.changeControlClient.isUnderChangeControl(resourceId);
        } catch (RuntimeException e) {
            LOG.warn("Cannot get the change control setting of resource [{}] from the service management, treating "
                    + "it as under change control: {}", resourceId, e.getMessage());
            return true;
        }
    }
}
