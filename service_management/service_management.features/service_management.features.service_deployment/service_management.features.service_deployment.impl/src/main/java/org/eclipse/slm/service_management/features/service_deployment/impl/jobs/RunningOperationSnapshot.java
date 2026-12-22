package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What of a running deployment, update (rollback) or undeployment is needed to complete it after a restart. Which
 * one is told by {@code correlationType} (null: update, as the first stored rows). Update: the data of its order
 * (which is only stored when the job finished) and the ids to load the instance and the target version again.
 * Deployment: the order and the data of the new service instance (which is only stored when the job finished).
 * Undeployment: the resource and who asked for it. Holds no secrets: the service option values are the ones of the
 * order, which is stored as they are when the job finished; the client secret of an instance and the secret variables
 * of the job only go to the ansible_service. Checks are not stored (see {@link RunningOperationStore}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record RunningOperationSnapshot(String correlationType, String userUuid, UUID resourceId, Order order,
                                Instance instance, Undeployment undeployment) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Instance(UUID id, List<String> tags, Map<String, String> metaData, UUID resourceId, UUID capabilityServiceId,
                    UUID serviceOfferingId, UUID serviceOfferingVersionId, List<Integer> ports, List<UUID> groupIds) {

        static Instance of(ServiceInstance i) {
            // without the tags and meta data the instance adds itself
            var tags = new java.util.ArrayList<>(i.getTags());
            tags.removeAll(ServiceInstance.PREDEFINED_TAGS);
            var metaData = new HashMap<>(i.getMetaData());
            ServiceInstance.PREDEFINED_META_DATA_KEYS.forEach(metaData::remove);
            return new Instance(i.getId(), tags, metaData, i.getResourceId(), i.getCapabilityServiceId(),
                    i.getServiceOfferingId(), i.getServiceOfferingVersionId(), i.getPorts(), i.getGroupIds());
        }

        ServiceInstance toServiceInstance() {
            return new ServiceInstance(id, tags == null ? List.of() : tags, metaData == null ? Map.of() : metaData,
                    resourceId, capabilityServiceId, serviceOfferingId, serviceOfferingVersionId,
                    ports == null ? List.of() : ports, groupIds == null ? List.of() : groupIds);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Undeployment(String onBehalfOf, UUID changeRequestId, String requestedVia) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Order(UUID id, Date created, UUID serviceInstanceId, UUID deploymentCapabilityServiceId,
                 List<ServiceOptionValue> serviceOptionValues, UUID serviceOfferingVersionId, String contentHash,
                 ServiceOrderType type, String triggeredBy, String reason, String onBehalfOf, UUID changeRequestId,
                 String requestedVia, UUID ansibleJobId, List<String> owners, List<String> operators) {

        static Order of(ServiceOrder o) {
            return new Order(o.getId(), o.getCreated(), o.getServiceInstanceId(), o.getDeploymentCapabilityServiceId(),
                    o.getServiceOptionValues(), o.getServiceOfferingVersionId(), o.getContentHash(), o.getType(),
                    o.getTriggeredBy(), o.getReason(), o.getOnBehalfOf(), o.getChangeRequestId(), o.getRequestedVia(),
                    o.getAnsibleJobId(), o.getOwners(), o.getOperators());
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
            o.setOwners(owners);
            o.setOperators(operators);
            return o;
        }
    }

    /** The snapshot of the run; null for a run that is not kept over a restart (checks). */
    static RunningOperationSnapshot of(ServiceJobRun run) {
        if (run instanceof UpdateJobRun update) {
            return new RunningOperationSnapshot(run.getCorrelationType(), update.getUserUuid(), update.getResourceId(),
                    Order.of(update.getServiceOrder()), null, null);
        } else if (run instanceof DeploymentJobRun deployment) {
            return new RunningOperationSnapshot(run.getCorrelationType(), deployment.getUserUuid(), null,
                    Order.of(deployment.getServiceOrder()), Instance.of(deployment.getServiceInstance()), null);
        } else if (run instanceof UndeploymentJobRun undeployment) {
            return new RunningOperationSnapshot(run.getCorrelationType(), undeployment.getUserUuid(),
                    undeployment.getResourceId(), null, null, new Undeployment(undeployment.getOnBehalfOf(),
                    undeployment.getChangeRequestId(), undeployment.getRequestedVia()));
        }
        return null;
    }
}
