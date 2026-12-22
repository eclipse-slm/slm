package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Completes cluster operations from the job events of the ansible_service (correlation types
 * {@link ClusterJob#CORRELATION_TYPE_CREATE}, {@link ClusterJob#CORRELATION_TYPE_SCALE},
 * {@link ClusterJob#CORRELATION_TYPE_DELETE}, id = cluster service id).
 *
 * <p>Idempotent: non-final events are ignored; the first final event of the submitted ansible job takes the operation
 * out of the {@link ClusterJobRegistry}, so duplicates, events of other jobs and events of unknown operations are
 * ignored. A successful job runs the completion of the operation. A failed, canceled or timed out job, and an operation
 * without job result after its timeout (see {@link ClusterJobRegistry#removeStaleClusterJobs()}), fail the operation:
 * a cluster still being created or deleted gets the status FAILED (it can only be deleted then), a failed scale changes
 * nothing; the user is notified. After a restart, clusters still in INSTALL or UNINSTALL are set to FAILED, as the
 * results of their jobs can no longer be processed.
 */
@Component
public class ClusterJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ClusterJobEventHandler.class);

    private final ClusterJobRegistry clusterJobRegistry;

    private final ClusterCreateFunctions clusterCreateFunctions;

    private final ClusterScaleFunctions clusterScaleFunctions;

    private final ClusterDeleteFunctions clusterDeleteFunctions;

    private final ClusterCapabilityServicePersistence clusterCapabilityServicePersistence;

    private final NotificationMessageSender notificationMessageSender;

    public ClusterJobEventHandler(ClusterJobRegistry clusterJobRegistry,
                                  ClusterCreateFunctions clusterCreateFunctions,
                                  ClusterScaleFunctions clusterScaleFunctions,
                                  ClusterDeleteFunctions clusterDeleteFunctions,
                                  ClusterCapabilityServicePersistence clusterCapabilityServicePersistence,
                                  NotificationMessageSender notificationMessageSender) {
        this.clusterJobRegistry = clusterJobRegistry;
        this.clusterCreateFunctions = clusterCreateFunctions;
        this.clusterScaleFunctions = clusterScaleFunctions;
        this.clusterDeleteFunctions = clusterDeleteFunctions;
        this.clusterCapabilityServicePersistence = clusterCapabilityServicePersistence;
        this.notificationMessageSender = notificationMessageSender;
    }

    @Override
    public Set<String> correlationTypes() {
        return Set.of(ClusterJob.CORRELATION_TYPE_CREATE, ClusterJob.CORRELATION_TYPE_SCALE,
                ClusterJob.CORRELATION_TYPE_DELETE);
    }

    @Override
    public void handle(AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status == null || !status.isFinal()) {
            return;
        }
        var optionalClusterJob = this.clusterJobRegistry.claim(event);
        if (optionalClusterJob.isEmpty()) {
            return;
        }
        var clusterJob = optionalClusterJob.get();
        try {
            this.finish(clusterJob, event);
        } finally {
            this.clusterJobRegistry.completed(clusterJob);
        }
    }

    private void finish(ClusterJob clusterJob, AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status != AnsibleJobStatus.SUCCESSFUL) {
            // errorMessage is already masked by the ansible_service
            LOG.warn("{} of cluster [id='{}'] failed: ansible job [id='{}'] finished with status {} (errorCode: {}): {}",
                    clusterJob.getCorrelationType(), clusterJob.getClusterServiceId(), event.getJobId(), status,
                    event.getErrorCode(), event.getErrorMessage());
            this.failOperation(clusterJob);
            return;
        }

        LOG.info("{} of cluster [id='{}']: ansible job [id='{}'] finished successfully", clusterJob.getCorrelationType(),
                clusterJob.getClusterServiceId(), event.getJobId());
        try {
            switch (clusterJob.getCorrelationType()) {
                case ClusterJob.CORRELATION_TYPE_CREATE ->
                        this.clusterCreateFunctions.completeInstall(clusterJob);
                case ClusterJob.CORRELATION_TYPE_SCALE -> this.clusterScaleFunctions.completeScale(clusterJob);
                case ClusterJob.CORRELATION_TYPE_DELETE -> this.clusterDeleteFunctions.completeDelete(clusterJob);
                default -> LOG.warn("Ignoring ansible job event of job [id='{}'] with correlation type '{}'",
                        event.getJobId(), clusterJob.getCorrelationType());
            }
        } catch (RuntimeException e) {
            // Class name only: messages of Consul / Vault client exceptions may contain tokens
            LOG.error("Completing {} of cluster [id='{}'] after ansible job [id='{}'] failed ({})",
                    clusterJob.getCorrelationType(), clusterJob.getClusterServiceId(), event.getJobId(),
                    e.getClass().getSimpleName());
        }
    }

    /** Fails the cluster operations without job result after their timeout. */
    @Scheduled(fixedDelayString = "${resource-management.clusters.stale-job-check-interval-ms:60000}",
            initialDelayString = "${resource-management.clusters.stale-job-check-interval-ms:60000}")
    public void failStaleOperations() {
        for (var clusterJob : this.clusterJobRegistry.removeStaleClusterJobs()) {
            this.failOperation(clusterJob);
        }
    }

    /**
     * After a restart no job result of a create or delete started before can be processed any more (the running
     * operations are not persisted): such clusters would stay in INSTALL / UNINSTALL forever.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void failOperationsInterruptedByRestart() {
        for (var cluster : this.clusterCapabilityServicePersistence.getAll()) {
            var status = cluster.getStatus();
            if (status == CapabilityServiceStatus.INSTALL || status == CapabilityServiceStatus.UNINSTALL) {
                LOG.warn("Cluster [id='{}'] was in status {} at startup: its job result is lost, setting it to FAILED",
                        cluster.getServiceId(), status);
                cluster.setStatus(CapabilityServiceStatus.FAILED);
                this.clusterCapabilityServicePersistence.update(cluster);
            }
        }
    }

    /**
     * A failed create or delete sets the cluster to FAILED (a half installed or half removed cluster can only be
     * deleted); a failed scale keeps the cluster as it is (the members are only changed on success). The user who
     * started the operation is notified, unless the operation was canceled by a delete of the cluster.
     */
    void failOperation(ClusterJob clusterJob) {
        try {
            var correlationType = clusterJob.getCorrelationType();
            if (ClusterJob.CORRELATION_TYPE_CREATE.equals(correlationType)
                    || ClusterJob.CORRELATION_TYPE_DELETE.equals(correlationType)) {
                var cluster = this.clusterCapabilityServicePersistence.getById(
                        UUID.fromString(clusterJob.getClusterServiceId()));
                // only the cluster still in the status of this operation: e.g. a create canceled by a delete must
                // not set the cluster being uninstalled to FAILED
                var expected = ClusterJob.CORRELATION_TYPE_CREATE.equals(correlationType)
                        ? CapabilityServiceStatus.INSTALL : CapabilityServiceStatus.UNINSTALL;
                if (cluster.isPresent() && cluster.get().getStatus() == expected) {
                    cluster.get().setStatus(CapabilityServiceStatus.FAILED);
                    this.clusterCapabilityServicePersistence.update(cluster.get());
                    LOG.info("Cluster [id='{}'] set to status FAILED", clusterJob.getClusterServiceId());
                }
            }
            if (clusterJob.getCanceledByDelete()) {
                // the user deleted the cluster: the end of the canceled job is no failure to report
                LOG.info("{} of cluster [id='{}'] was canceled by the delete of the cluster",
                        clusterJob.getCorrelationType(), clusterJob.getClusterServiceId());
                return;
            }
            this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                    clusterJob.getUserUuid(),
                    NotificationCategory.RESOURCES,
                    NotificationSubCategory.CLUSTER,
                    NotificationEventType.FAILED,
                    ClusterNotifications.payload(clusterJob.getClusterCapabilityService())));
        } catch (RuntimeException e) {
            LOG.error("Failing {} of cluster [id='{}'] failed ({})", clusterJob.getCorrelationType(),
                    clusterJob.getClusterServiceId(), e.getClass().getSimpleName());
        }
    }
}
