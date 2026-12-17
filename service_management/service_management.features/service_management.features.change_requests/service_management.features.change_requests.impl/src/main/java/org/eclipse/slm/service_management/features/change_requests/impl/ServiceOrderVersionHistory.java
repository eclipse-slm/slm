package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Versions that ran on a service instance, from its orders: successful deployments, updates and rollbacks whose
 * post-deployment check did not fail. The directly previous version (stack semantics of the manual rollback, see
 * {@link ServiceInstancesHandler#defaultRollbackTarget(List)}) comes first, then the others, newest first; the current
 * version is left out. Each with the content hash of its newest such run; orders without a hash (before it was
 * recorded) give null, so such a rollback needs an approval.
 */
@Component
class ServiceOrderVersionHistory implements ServiceInstanceVersionHistory {

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    ServiceOrderVersionHistory(ServiceOrderJpaRepository serviceOrderJpaRepository) {
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
    }

    @Override
    public List<RanVersion> versionsRunBefore(UUID serviceInstanceId) {
        if (serviceInstanceId == null) {
            return List.of();
        }
        return ranBefore(this.serviceOrderJpaRepository.findByServiceInstanceId(serviceInstanceId));
    }

    static List<RanVersion> ranBefore(List<ServiceOrder> orders) {
        var successful = orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL
                        && o.getServiceOfferingVersionId() != null)
                .sorted(Comparator.comparing(ServiceOrder::getCreated).reversed())
                .toList();
        if (successful.isEmpty()) {
            return List.of();
        }
        var current = successful.get(0).getServiceOfferingVersionId();
        // newest run per version that did not fail its post-deployment check
        var newestRun = new LinkedHashMap<UUID, ServiceOrder>();
        for (var order : successful) {
            if (order.getVerificationState() != VerificationState.FAILED) {
                newestRun.putIfAbsent(order.getServiceOfferingVersionId(), order);
            }
        }
        newestRun.remove(current);

        var result = new ArrayList<RanVersion>();
        // the previous version comes first and is marked; if none of its runs passed the check, without hash (a
        // person decides). Without a previous version (e.g. after a rollback to the first one) nothing is marked.
        ServiceInstancesHandler.defaultRollbackTarget(orders).filter(previous -> !previous.equals(current))
                .ifPresent(previous -> {
                    var run = newestRun.remove(previous);
                    result.add(new RanVersion(previous, run == null ? null : run.getContentHash(), true));
                });
        newestRun.forEach((versionId, order) -> result.add(new RanVersion(versionId, order.getContentHash(), false)));
        return result;
    }
}
