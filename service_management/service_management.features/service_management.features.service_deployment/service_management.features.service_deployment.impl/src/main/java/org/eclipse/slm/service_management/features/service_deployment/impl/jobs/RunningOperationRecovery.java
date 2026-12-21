package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Puts the updates and rollbacks that were running when the service management stopped back into the
 * {@link ServiceJobRegistry}. It runs while the beans are created, before the job events are consumed, so the final
 * event of such a job (kept by the durable queue) completes the operation as if nothing had happened. An operation
 * whose instance or version is gone is dropped; one that never gets its event is dropped by the stale cleanup of the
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
            var order = snapshot.order().toServiceOrder();
            var instance = this.serviceInstancePersistence.getByIdUnfiltered(entity.getServiceInstanceId()).orElse(null);
            var version = instance == null ? null
                    : this.serviceOfferingHandler.getServiceOfferingById(instance.getServiceOfferingId())
                            .hasVersionWithId(order.getServiceOfferingVersionId()).orElse(null);
            if (version == null) {
                LOG.warn("Dropping stored operation [key='{}']: its service instance or version no longer exists",
                        entity.getKey());
                this.store.delete(entity.getKey());
                return;
            }
            var run = new UpdateJobRun(snapshot.userUuid(), entity.getServiceInstanceId(), order,
                    snapshot.resourceId(), version);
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
}
