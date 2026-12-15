package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/** Deletes the AAS and the complete change log of instances that were undeployed longer ago than the retention. */
@Component
public class ChangeLogRetentionJob {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeLogRetentionJob.class);

    private final ChangeLogServiceImpl changeLogService;
    private final ChangeLogEntryRepository repository;
    private final ServiceInstanceAasHandler aasHandler;
    private final ChangeLogProperties properties;

    public ChangeLogRetentionJob(ChangeLogServiceImpl changeLogService, ChangeLogEntryRepository repository,
                                 ServiceInstanceAasHandler aasHandler, ChangeLogProperties properties) {
        this.changeLogService = changeLogService;
        this.repository = repository;
        this.aasHandler = aasHandler;
        this.properties = properties;
    }

    @Scheduled(cron = "${slm.change-log.undeployed-retention-cron:0 45 3 * * *}")
    public void deleteExpiredUndeployed() {
        var retention = properties.getUndeployedRetention();
        if (retention.isZero()) return;
        var cutoff = Instant.now().minus(retention);
        for (UUID id : repository.findAllServiceInstanceIds()) {
            try {
                var entries = ((ChangeLogService) changeLogService).getEntries(id);
                var undeployed = entries.stream().filter(e -> "UNDEPLOY".equals(e.getEntry().getAction())
                        && "SUCCESSFUL".equals(e.getEntry().getDetails().get("result"))).findFirst();
                if (undeployed.isPresent() && undeployed.get().getReceivedAt().isBefore(cutoff)) {
                    aasHandler.deleteAas(id);
                    changeLogService.deleteAll(id);
                    LOG.info("Deleted AAS and change log of service instance {} (undeployed longer than {})", id, retention);
                }
            } catch (RuntimeException e) {
                LOG.warn("Retention of undeployed instance {} failed: {}", id, e.getMessage());
            }
        }
    }
}
