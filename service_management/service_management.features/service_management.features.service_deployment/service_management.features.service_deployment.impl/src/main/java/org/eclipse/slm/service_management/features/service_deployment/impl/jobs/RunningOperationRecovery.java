package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Puts the deployments, updates, rollbacks and undeployments that were running when the service management stopped back into the
 * {@link ServiceJobRegistry}. It runs while the beans are created, before the job events are consumed, so the final
 * event of such a job (kept by the durable queue) completes the operation as if nothing had happened. An operation
 * whose instance or version is gone (a deployment: whose instance already exists) is dropped; one that never gets its event is dropped by the stale cleanup of the
 * registry.
 */
@Component
public class RunningOperationRecovery implements InitializingBean {

    private static final Logger LOG = LoggerFactory.getLogger(RunningOperationRecovery.class);

    private final RunningOperationStore store;
    private final ServiceJobRegistry registry;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ServiceOfferingHandler serviceOfferingHandler;

    public RunningOperationRecovery(RunningOperationStore store, ServiceJobRegistry registry,
                                    ServiceInstancePersistence serviceInstancePersistence,
                                    ServiceOfferingHandler serviceOfferingHandler) {
        this.store = store;
        this.registry = registry;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceOfferingHandler = serviceOfferingHandler;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            for (var stored : this.store.loadAll()) {
                this.restore(stored);
            }
        } catch (Exception e) {
            // never keeps the service from starting
            LOG.warn("Restoring the running operations failed ({})", e.getClass().getSimpleName());
        }
    }

    private void restore(RunningOperationStore.Stored stored) {
        var entity = stored.entity();
        try {
            var snapshot = stored.snapshot();
            var type = snapshot.correlationType() == null ? ServiceJobRun.CORRELATION_TYPE_UPDATE
                    : snapshot.correlationType();
            var run = switch (type) {
                case ServiceJobRun.CORRELATION_TYPE_UPDATE -> this.updateRun(entity, snapshot);
                case ServiceJobRun.CORRELATION_TYPE_DEPLOY -> this.deploymentRun(entity, snapshot);
                case ServiceJobRun.CORRELATION_TYPE_UNDEPLOY -> this.undeploymentRun(entity, snapshot);
                default -> null;
            };
            if (run == null) {
                LOG.warn("Dropping stored operation [key='{}']: its service instance or version is gone or its type "
                        + "'{}' is not restorable", entity.getKey(), type);
                this.store.delete(entity.getKey());
                return;
            }
            run.setSubmittedAt(entity.getSubmittedAt());
            run.setAnsibleJobId(entity.getAnsibleJobId());
            if (this.registry.restore(run)) {
                LOG.info("Restored running {} of service instance [id='{}'], waiting for ansible job [id='{}']",
                        run.getCorrelationType(), run.getServiceInstanceId(), run.getAnsibleJobId());
            }
        } catch (Exception e) {
            LOG.warn("Stored operation [key='{}'] could not be restored ({})", entity.getKey(),
                    e.getClass().getSimpleName());
        }
    }

    private ServiceJobRun updateRun(RunningServiceOperationEntity entity, RunningOperationSnapshot snapshot) throws Exception {
        var order = snapshot.order().toServiceOrder();
        var instance = this.serviceInstancePersistence.getByIdUnfiltered(entity.getServiceInstanceId()).orElse(null);
        var version = instance == null ? null
                : this.serviceOfferingHandler.getServiceOfferingById(instance.getServiceOfferingId())
                        .hasVersionWithId(order.getServiceOfferingVersionId()).orElse(null);
        if (version == null) {
            return null;
        }
        return new UpdateJobRun(snapshot.userUuid(), entity.getServiceInstanceId(), order, snapshot.resourceId(),
                version);
    }

    /** The instance is only created when the job finished: if it exists already, this run was completed before. */
    private ServiceJobRun deploymentRun(RunningServiceOperationEntity entity, RunningOperationSnapshot snapshot) {
        if (snapshot.order() == null || snapshot.instance() == null
                || this.serviceInstancePersistence.getByIdUnfiltered(entity.getServiceInstanceId()).isPresent()) {
            return null;
        }
        return new DeploymentJobRun(snapshot.userUuid(), snapshot.instance().toServiceInstance(),
                snapshot.order().toServiceOrder());
    }

    private ServiceJobRun undeploymentRun(RunningServiceOperationEntity entity, RunningOperationSnapshot snapshot) {
        if (snapshot.resourceId() == null
                || this.serviceInstancePersistence.getByIdUnfiltered(entity.getServiceInstanceId()).isEmpty()) {
            return null;
        }
        var run = new UndeploymentJobRun(snapshot.userUuid(), entity.getServiceInstanceId(), snapshot.resourceId());
        var undeployment = snapshot.undeployment();
        if (undeployment != null) {
            run.setOnBehalfOf(undeployment.onBehalfOf());
            run.setChangeRequestId(undeployment.changeRequestId());
            run.setRequestedVia(undeployment.requestedVia());
        }
        return run;
    }
}
