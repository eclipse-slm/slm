package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Deletes AAS, change log and provenance row of instances that were undeployed (or whose first deployment failed)
 * longer ago than {@code service-management.change-log.undeployed-retention}.
 */
@Component
public class ChangeLogRetentionJob {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeLogRetentionJob.class);

    private final ChangeLogServiceImpl changeLogService;
    private final InstanceProvenanceService provenance;
    private final InstanceProvenanceRepository provenanceRepository;
    private final ServiceInstanceAasHandler aasHandler;
    private final ChangeLogProperties properties;

    public ChangeLogRetentionJob(ChangeLogServiceImpl changeLogService, InstanceProvenanceService provenance,
                                 InstanceProvenanceRepository provenanceRepository,
                                 ServiceInstanceAasHandler aasHandler, ChangeLogProperties properties) {
        this.changeLogService = changeLogService;
        this.provenance = provenance;
        this.provenanceRepository = provenanceRepository;
        this.aasHandler = aasHandler;
        this.properties = properties;
    }

    @Scheduled(cron = "${service-management.change-log.undeployed-retention-cron:0 45 3 * * *}")
    public void deleteExpired() {
        var retention = properties.getUndeployedRetention();
        if (retention.isZero()) return;
        var cutoff = Instant.now().minus(retention);
        for (var row : provenanceRepository.findByStateInAndStateChangedAtBefore(
                List.of(InstanceProvenanceService.UNDEPLOYED, InstanceProvenanceService.FAILED), cutoff)) {
            var id = row.getServiceInstanceId();
            try {
                aasHandler.deleteAas(id);
                changeLogService.deleteAll(id);
                provenance.delete(id);
                LOG.info("Deleted AAS, change log and provenance of service instance {} ({} longer than {})",
                        id, row.getState(), retention);
            } catch (RuntimeException e) {
                LOG.warn("Retention of instance {} failed: {}", id, e.getMessage());
            }
        }
    }
}
