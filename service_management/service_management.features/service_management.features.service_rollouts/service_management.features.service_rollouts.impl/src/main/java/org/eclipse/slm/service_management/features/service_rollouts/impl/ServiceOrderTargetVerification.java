package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link ServiceRolloutTargetVerification} from the post-deployment check of the service management: the verification
 * state of the target's service order.
 * <ul>
 *     <li>none (no check configured, or no order) → {@code NONE}; {@code PENDING} → {@code PENDING};
 *     {@code PASSED} → {@code PASSED};</li>
 *     <li>{@code FAILED} → {@code ROLLED_BACK} if a rollback order of the instance follows the checked order (the
 *     automatic rollback of the check), otherwise {@code FAILED} (the rollback was not possible);</li>
 *     <li>{@code INCONCLUSIVE}, {@code ABORTED} → {@code FAILED}.</li>
 * </ul>
 */
@Component
public class ServiceOrderTargetVerification implements ServiceRolloutTargetVerification {

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    public ServiceOrderTargetVerification(ServiceOrderJpaRepository serviceOrderJpaRepository) {
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
    }

    @Override
    public Result verificationOf(UUID serviceOrderId) {
        var order = this.serviceOrderJpaRepository.findById(serviceOrderId).orElse(null);
        if (order == null || order.getVerificationState() == null) {
            return Result.of(Outcome.NONE);
        }
        return switch (order.getVerificationState()) {
            case PENDING -> Result.of(Outcome.PENDING);
            case PASSED -> Result.of(Outcome.PASSED);
            case FAILED -> this.rollbackAfter(order)
                    .map(rollback -> new Result(Outcome.ROLLED_BACK, "automatic rollback (order " + rollback.getId() + ")"))
                    .orElseGet(() -> new Result(Outcome.FAILED, "check failed, no automatic rollback"));
            case INCONCLUSIVE -> new Result(Outcome.FAILED, "no check passed during the observation window");
            case ABORTED -> new Result(Outcome.FAILED, "verification aborted (instance changed meanwhile)");
        };
    }

    /** The first rollback order of the same instance created after the checked order. */
    private Optional<ServiceOrder> rollbackAfter(ServiceOrder checked) {
        return this.serviceOrderJpaRepository.findByServiceInstanceId(checked.getServiceInstanceId()).stream()
                .filter(o -> o.getType() == ServiceOrderType.ROLLBACK && !o.getId().equals(checked.getId())
                        && o.getCreated() != null && checked.getCreated() != null
                        && o.getCreated().after(checked.getCreated()))
                .min(Comparator.comparing(ServiceOrder::getCreated));
    }
}
