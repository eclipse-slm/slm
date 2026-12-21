package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** See {@link ResourceJobGuard}. If the service management cannot answer, the resource counts as under change control. */
@Component
public class ResourceJobGuardImpl implements ResourceJobGuard {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceJobGuardImpl.class);

    private final ChangeControlClient changeControlClient;

    public ResourceJobGuardImpl(ChangeControlClient changeControlClient) {
        this.changeControlClient = changeControlClient;
    }

    @Override
    public void check(ResourceOperation operation) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            // internal flow of the resource management (no request)
            return;
        }
        switch (SlmOperatorAccess.decide(authentication)) {
            case AGENT_OR_DEVICE -> throw new AccessDeniedException("Agents and devices cannot start "
                    + operation.kind() + " themselves");
            case NOT_OPERATOR -> throw new AccessDeniedException("Starting " + operation.kind()
                    + " needs the role slm-operator");
            case ALLOWED -> {
            }
        }
        if (!operation.kind().changesTarget()) {
            return;
        }
        for (var resourceId : operation.resourceIds()) {
            if (!this.isUnderChangeControl(resourceId)) {
                continue;
            }
            if (SlmOperatorAccess.isAdmin(authentication)) {
                LOG.warn("Admin [{}] starts {} on resource [{}] under change control (no change request for jobs of "
                        + "the resource management)", authentication.getName(), operation.kind(), resourceId);
                continue;
            }
            throw new ResourceUnderChangeControlException("Resource [" + resourceId + "] is under change control: "
                    + operation.kind() + " is only allowed for admins");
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
