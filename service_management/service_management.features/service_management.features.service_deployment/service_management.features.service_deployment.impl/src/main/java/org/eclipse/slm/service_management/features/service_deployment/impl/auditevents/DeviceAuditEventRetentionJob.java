package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogProperties;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Deletes stored device audit events along with the change log, so that they neither outlive it nor fill up
 * {@code max-events-per-instance} for good:
 * <ul>
 *     <li>events received longer ago than the retention of the change log
 *     ({@code service-management.change-log.retention}, 0 = never), whatever their change log status. Never earlier than
 *     {@code max-age} of the events: until then a device may resend an event, which must stay a duplicate.</li>
 *     <li>all events of service instances the SLM does not know any more (neither live nor in the provenance, i.e.
 *     their change log was deleted after the undeployed retention).</li>
 * </ul>
 * Runs after the retention jobs of the change log.
 */
@Component
public class DeviceAuditEventRetentionJob {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceAuditEventRetentionJob.class);

    private final DeviceAuditEventJpaRepository repository;
    private final InstanceProvenanceAccess instanceProvenanceAccess;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final DeviceAuditEventProperties properties;
    private final ChangeLogProperties changeLogProperties;
    private final Clock clock;

    @Autowired
    public DeviceAuditEventRetentionJob(DeviceAuditEventJpaRepository repository,
                                        InstanceProvenanceAccess instanceProvenanceAccess,
                                        ServiceInstancePersistence serviceInstancePersistence,
                                        DeviceAuditEventProperties properties,
                                        ChangeLogProperties changeLogProperties) {
        this(repository, instanceProvenanceAccess, serviceInstancePersistence, properties, changeLogProperties,
                Clock.systemUTC());
    }

    DeviceAuditEventRetentionJob(DeviceAuditEventJpaRepository repository,
                                 InstanceProvenanceAccess instanceProvenanceAccess,
                                 ServiceInstancePersistence serviceInstancePersistence,
                                 DeviceAuditEventProperties properties,
                                 ChangeLogProperties changeLogProperties, Clock clock) {
        this.repository = repository;
        this.instanceProvenanceAccess = instanceProvenanceAccess;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.properties = properties;
        this.changeLogProperties = changeLogProperties;
        this.clock = clock;
    }

    @Scheduled(cron = "${service-management.audit-events.retention-cron:0 0 4 * * *}")
    public void applyRetention() {
        this.deleteExpired();
        this.deleteOfUnknownInstances();
    }

    private void deleteExpired() {
        var retention = this.changeLogProperties.getRetention();
        if (retention.isZero()) {
            return;
        }
        var maxAge = this.properties.getMaxAge();
        var effective = retention.compareTo(maxAge) < 0 ? maxAge : retention;
        try {
            var deleted = this.repository.deleteReceivedBefore(Instant.now(this.clock).minus(effective));
            if (deleted > 0) {
                LOG.info("Deleted {} device audit events older than {}", deleted, effective);
            }
        } catch (RuntimeException e) {
            LOG.warn("Deleting expired device audit events failed: {}", e.toString());
        }
    }

    private void deleteOfUnknownInstances() {
        for (var serviceInstanceId : this.repository.findServiceInstanceIds()) {
            try {
                if (this.instanceProvenanceAccess.exists(serviceInstanceId)
                        || this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId).isPresent()) {
                    continue;
                }
                var deleted = this.repository.deleteOfServiceInstance(serviceInstanceId);
                LOG.info("Deleted {} device audit events of service instance [id='{}'], which does not exist any more",
                        deleted, serviceInstanceId);
            } catch (RuntimeException e) {
                LOG.warn("Deleting the device audit events of service instance [id='{}'] failed: {}",
                        serviceInstanceId, e.toString());
            }
        }
    }
}
