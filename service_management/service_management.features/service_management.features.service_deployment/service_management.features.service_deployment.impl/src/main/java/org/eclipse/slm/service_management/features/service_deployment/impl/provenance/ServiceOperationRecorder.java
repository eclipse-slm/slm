package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes the change log entry of every deploy, update and undeploy at the end of its job (also without a change
 * request). The entry id derives from the job id, so the entry exists once per job. Context from other modules
 * (change request, policy, model, ...) comes through {@link ChangeLogContextProvider}s.
 */
@Component
public class ServiceOperationRecorder {

    /** State captured before the completion logic of the handlers changes it. */
    public record Before(String fromVersion) {}

    private final ChangeLogService changeLogService;
    private final ServiceInstancePersistence persistence;
    private final ServiceOfferingVersionJpaRepository versions;
    private final ServiceInstanceAasHandler aasHandler;
    private final ObjectProvider<ChangeLogContextProvider> contextProviders;

    public ServiceOperationRecorder(ChangeLogService changeLogService, ServiceInstancePersistence persistence,
                                    ServiceOfferingVersionJpaRepository versions, ServiceInstanceAasHandler aasHandler,
                                    ObjectProvider<ChangeLogContextProvider> contextProviders) {
        this.changeLogService = changeLogService;
        this.persistence = persistence;
        this.versions = versions;
        this.aasHandler = aasHandler;
        this.contextProviders = contextProviders;
    }

    public Before before(ServiceJobRun jobRun) {
        try {
            return new Before(persistence.getByIdUnfiltered(jobRun.getServiceInstanceId())
                    .flatMap(i -> versions.findById(i.getServiceOfferingVersionId()))
                    .map(v -> v.getVersion()).orElse(null));
        } catch (RuntimeException e) {
            return new Before(null);
        }
    }

    public void record(ServiceJobRun jobRun, AnsibleJobEventMessage event, Before before) {
        var instanceId = jobRun.getServiceInstanceId();
        var jobId = event.getJobId() == null ? null : event.getJobId().toString();
        var successful = event.getStatus() == org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus.SUCCESSFUL;
        String action;
        String toVersion = null;
        switch (jobRun.getCorrelationType()) {
            case ServiceJobRun.CORRELATION_TYPE_DEPLOY -> {
                action = "DEPLOY";
                toVersion = persistence.getByIdUnfiltered(instanceId)
                        .flatMap(i -> versions.findById(i.getServiceOfferingVersionId())).map(v -> v.getVersion()).orElse(null);
                if (toVersion == null && jobRun instanceof org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun d) {
                    toVersion = versions.findById(d.getServiceInstance().getServiceOfferingVersionId()).map(v -> v.getVersion()).orElse(null);
                }
            }
            case ServiceJobRun.CORRELATION_TYPE_UPDATE -> {
                action = "UPDATE";
                toVersion = jobRun instanceof UpdateJobRun u ? u.getServiceOfferingVersion().getVersion() : null;
            }
            default -> action = "UNDEPLOY";
        }

        var details = new LinkedHashMap<String, String>();
        details.put("result", successful ? "SUCCESSFUL" : "FAILED");
        details.put("jobStatus", String.valueOf(event.getStatus()));
        details.put("resourceId", resourceId(jobRun));

        var base = new ChangeLogEntry(
                UUID.nameUUIDFromBytes(("job:" + jobId).getBytes(StandardCharsets.UTF_8)),
                Instant.now(), action,
                new ChangeLogActor(ChangeLogActorType.HUMAN, jobRun.getUserUuid(), "slm"),
                null, null, null, null, List.of(), List.of(), jobId, null,
                before == null ? null : before.fromVersion(), toVersion,
                action + (successful ? " succeeded" : " failed"), details);
        var entry = jobId == null ? base : withContext(base, jobId);
        // an instance that was never created has a log too: it is keyed by the id the deployment generated up front
        changeLogService.append(instanceId, entry);

        if (successful && ServiceJobRun.CORRELATION_TYPE_DEPLOY.equals(jobRun.getCorrelationType())) {
            aasHandler.ensureAas(instanceId);
        }
    }

    private static String resourceId(ServiceJobRun jobRun) {
        if (jobRun instanceof UpdateJobRun u) return String.valueOf(u.getResourceId());
        if (jobRun instanceof org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun u) return String.valueOf(u.getResourceId());
        if (jobRun instanceof org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun d) return String.valueOf(d.getServiceInstance().getResourceId());
        return "";
    }

    private ChangeLogEntry withContext(ChangeLogEntry base, String jobId) {
        for (var provider : contextProviders.orderedStream().toList()) {
            var ctx = provider.contextForJob(jobId);
            if (ctx == null) continue;
            var details = new LinkedHashMap<>(ctx.getDetails());
            details.putAll(base.getDetails());
            return new ChangeLogEntry(base.getEntryId(), base.getOccurredAt(), base.getAction(),
                    ctx.getActor() != null ? ctx.getActor() : base.getActor(), ctx.getRequestRef(), ctx.getChangeRequestId(),
                    ctx.getModel(), ctx.getDiffRef(), ctx.getEvidenceRefs(), ctx.getApprovals(), base.getJobId(),
                    ctx.getPolicy(), base.getFromVersion(), base.getToVersion(),
                    ctx.getSummary() != null ? ctx.getSummary() : base.getSummary(), details);
        }
        return base;
    }
}
