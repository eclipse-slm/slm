package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;

/**
 * Extension point: checks a target before it is planned (preview / create) and again right before it starts, e.g.
 * whether other service instances depend on the version that is replaced. Implement it as Spring bean; all beans are
 * applied in their order, the first result that is not {@link ServiceRolloutTargetCheckResult.Decision#ALLOW} wins.
 * Without beans every target is allowed.
 */
public interface ServiceRolloutTargetCheck {

    /**
     * @param rollout  the rollout (not yet stored during planning)
     * @param target   the target with its from / to version resolved
     * @param instance the current state of the service instance
     */
    ServiceRolloutTargetCheckResult check(ServiceRollout rollout, ServiceRolloutTarget target, ServiceInstance instance);
}
