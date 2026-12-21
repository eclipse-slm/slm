package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;

import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * What of an {@link UpdateJobRun} is needed to complete it after a restart: the data of its order (which is only
 * stored when the job finished) and the ids to load the instance and the target version again. Holds no secrets: the
 * service option values are the ones of the order, which is stored as they are.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record RunningOperationSnapshot(String userUuid, UUID resourceId, Order order) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Order(UUID id, Date created, UUID serviceInstanceId, UUID deploymentCapabilityServiceId,
                 List<ServiceOptionValue> serviceOptionValues, UUID serviceOfferingVersionId, String contentHash,
                 ServiceOrderType type, String triggeredBy, String reason, String onBehalfOf, UUID changeRequestId,
                 String requestedVia, UUID ansibleJobId) {

        static Order of(ServiceOrder o) {
            return new Order(o.getId(), o.getCreated(), o.getServiceInstanceId(), o.getDeploymentCapabilityServiceId(),
                    o.getServiceOptionValues(), o.getServiceOfferingVersionId(), o.getContentHash(), o.getType(),
                    o.getTriggeredBy(), o.getReason(), o.getOnBehalfOf(), o.getChangeRequestId(), o.getRequestedVia(),
                    o.getAnsibleJobId());
        }

        ServiceOrder toServiceOrder() {
            // not new ServiceOrder(id): that marks the entity as already persisted, but it is stored when the job finished
            var o = new ServiceOrder();
            o.setId(id);
            o.setCreated(created);
            o.setServiceInstanceId(serviceInstanceId);
            o.setDeploymentCapabilityServiceId(deploymentCapabilityServiceId);
            o.setServiceOptionValues(serviceOptionValues == null ? List.of() : serviceOptionValues);
            o.setServiceOfferingVersionId(serviceOfferingVersionId);
            o.setContentHash(contentHash);
            o.setType(type);
            o.setTriggeredBy(triggeredBy);
            o.setReason(reason);
            o.setOnBehalfOf(onBehalfOf);
            o.setChangeRequestId(changeRequestId);
            o.setRequestedVia(requestedVia);
            o.setAnsibleJobId(ansibleJobId);
            return o;
        }
    }

    static RunningOperationSnapshot of(UpdateJobRun run) {
        return new RunningOperationSnapshot(run.getUserUuid(), run.getResourceId(), Order.of(run.getServiceOrder()));
    }
}
