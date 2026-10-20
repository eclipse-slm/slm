package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.resource_management.features.capabilities.jobs.AnsibleJobEventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Completes cluster operations from the job events of the ansible_service (correlation types
 * {@link ClusterJob#CORRELATION_TYPE_CREATE}, {@link ClusterJob#CORRELATION_TYPE_SCALE},
 * {@link ClusterJob#CORRELATION_TYPE_DELETE}, id = cluster service id).
 *
 * <p>Idempotent: non-final events are ignored; the first final event of the submitted ansible job takes the operation
 * out of the {@link ClusterJobRegistry}, so duplicates, events of other jobs and events of unknown operations are
 * ignored. A successful job runs the completion of the operation; a failed, canceled or timed out job is only logged
 * (a cluster being created keeps the Consul status INSTALL, no cleanup).
 */
@Component
public class ClusterJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ClusterJobEventHandler.class);

    private final ClusterJobRegistry clusterJobRegistry;

    private final ClusterCreateFunctions clusterCreateFunctions;

    private final ClusterScaleFunctions clusterScaleFunctions;

    private final ClusterDeleteFunctions clusterDeleteFunctions;

    public ClusterJobEventHandler(ClusterJobRegistry clusterJobRegistry,
                                  ClusterCreateFunctions clusterCreateFunctions,
                                  ClusterScaleFunctions clusterScaleFunctions,
                                  ClusterDeleteFunctions clusterDeleteFunctions) {
        this.clusterJobRegistry = clusterJobRegistry;
        this.clusterCreateFunctions = clusterCreateFunctions;
        this.clusterScaleFunctions = clusterScaleFunctions;
        this.clusterDeleteFunctions = clusterDeleteFunctions;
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

        if (status != AnsibleJobStatus.SUCCESSFUL) {
            // errorMessage is already masked by the ansible_service
            LOG.warn("{} of cluster [id='{}'] failed: ansible job [id='{}'] finished with status {} (errorCode: {}): {}{}",
                    clusterJob.getCorrelationType(), clusterJob.getClusterServiceId(), event.getJobId(), status,
                    event.getErrorCode(), event.getErrorMessage(),
                    ClusterJob.CORRELATION_TYPE_CREATE.equals(clusterJob.getCorrelationType())
                            ? ". Cluster keeps status INSTALL." : "");
            return;
        }

        LOG.info("{} of cluster [id='{}']: ansible job [id='{}'] finished successfully", clusterJob.getCorrelationType(),
                clusterJob.getClusterServiceId(), event.getJobId());
        try {
            switch (clusterJob.getCorrelationType()) {
                case ClusterJob.CORRELATION_TYPE_CREATE ->
                        this.clusterCreateFunctions.completeInstall(clusterJob, event.getArtifactData());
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
}
