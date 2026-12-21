package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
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

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ServiceOperationRecorder.class);

    /** State captured before the completion logic of the handlers changes it. */
    public record Before(String fromVersion) {}

    private final ChangeLogServiceImpl changeLogService;
    private final ServiceInstancePersistence persistence;
    private final ServiceOfferingVersionJpaRepository versions;
    private final ServiceInstanceAasHandler aasHandler;
    private final InstanceProvenanceService provenance;
    private final ObjectProvider<ChangeLogContextProvider> contextProviders;

    public ServiceOperationRecorder(ChangeLogServiceImpl changeLogService, ServiceInstancePersistence persistence,
                                    ServiceOfferingVersionJpaRepository versions, ServiceInstanceAasHandler aasHandler,
                                    InstanceProvenanceService provenance, ObjectProvider<ChangeLogContextProvider> contextProviders) {
        this.changeLogService = changeLogService;
        this.persistence = persistence;
        this.versions = versions;
        this.aasHandler = aasHandler;
        this.provenance = provenance;
        this.contextProviders = contextProviders;
    }

    public Before before(ServiceJobRun jobRun) {
        try {
            // instances of before the provenance feature get their row now, so that it survives an undeployment
            persistence.getByIdUnfiltered(jobRun.getServiceInstanceId()).ifPresent(i -> {
                if (provenance.find(i.getId()).isEmpty()) {
                    provenance.record(i.getId(), i.getResourceId(), i.getServiceOfferingVersionId(),
                            InstanceProvenanceService.DEPLOYED, persistence.getOwnerGroups(i.getId()));
                }
            });
            return new Before(persistence.getByIdUnfiltered(jobRun.getServiceInstanceId())
                    .flatMap(i -> versions.findById(i.getServiceOfferingVersionId()))
                    .map(v -> v.getVersion()).orElse(null));
        } catch (RuntimeException e) {
            return new Before(null);
        }
    }

    public void record(ServiceJobRun jobRun, AnsibleJobEventMessage event, Before before) {
        record(jobRun, event, before, null);
    }

    /**
     * @param completionError class name of the exception that the completion logic of the handler ended with, null if
     *                        it succeeded; the entry and the state are written all the same
     */
    public void record(ServiceJobRun jobRun, AnsibleJobEventMessage event, Before before, String completionError) {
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
                action = jobRun instanceof UpdateJobRun r && r.isRollback() ? "ROLLBACK" : "UPDATE";
                toVersion = jobRun instanceof UpdateJobRun u ? u.getServiceOfferingVersion().getVersion() : null;
            }
            default -> action = "UNDEPLOY";
        }

        var details = new LinkedHashMap<String, String>();
        details.put("result", successful ? "SUCCESSFUL" : "FAILED");
        details.put("jobStatus", String.valueOf(event.getStatus()));
        details.put("resourceId", resourceId(jobRun));
        if (completionError != null) {
            details.put("completionError", completionError);
        }

        var order = serviceOrder(jobRun);
        var undeployment = jobRun instanceof UndeploymentJobRun u ? u : null;
        var onBehalfOf = order != null ? order.getOnBehalfOf()
                : undeployment != null ? undeployment.getOnBehalfOf() : null;
        var changeRequestId = order != null ? order.getChangeRequestId()
                : undeployment != null ? undeployment.getChangeRequestId() : null;
        var requestedVia = order != null ? order.getRequestedVia()
                : undeployment != null ? undeployment.getRequestedVia() : null;
        if (requestedVia != null && !requestedVia.isBlank()) {
            // the client the operation came through, e.g. an agent gateway acting with the user's token
            details.put("via", requestedVia);
        }
        if (onBehalfOf != null && !onBehalfOf.isBlank()) {
            // a deferred or system job: the token identity is not the person who decided
            details.put("onBehalfOf", onBehalfOf);
        }
        var actor = onBehalfOf != null && !onBehalfOf.isBlank()
                ? new ChangeLogActor(ChangeLogActorType.SYSTEM, jobRun.getUserUuid(), "slm")
                : new ChangeLogActor(ChangeLogActorType.HUMAN, jobRun.getUserUuid(), "slm");
        var base = new ChangeLogEntry(
                jobId != null ? UUID.nameUUIDFromBytes(("job:" + jobId).getBytes(StandardCharsets.UTF_8))
                        : UUID.nameUUIDFromBytes(("op:" + jobRun.getCorrelationType() + ":" + instanceId + ":"
                                + jobRun.getSubmittedAt()).getBytes(StandardCharsets.UTF_8)),
                Instant.now(), action,
                actor,
                null, changeRequestId, null, null, List.of(), List.of(), jobId, null,
                before == null ? null : before.fromVersion(), toVersion,
                action + (successful ? " succeeded" : " failed") + (completionError != null ? " (completion failed)" : ""),
                details, orderId(jobRun));
        // an instance that was never created has a log too: it is keyed by the id the deployment generated up front
        try {
            // context providers of other modules must not cost the entry: without their context it is still written
            var entry = base;
            if (jobId != null) {
                try {
                    entry = withContext(base, jobId);
                } catch (RuntimeException e) {
                    LOG.warn("Change log context of job {} unavailable ({}), entry written without it", jobId,
                            e.getClass().getSimpleName());
                    var withError = new LinkedHashMap<>(base.getDetails());
                    withError.put("contextError", e.getClass().getSimpleName());
                    entry = copyWithDetails(base, withError);
                }
            }
            // a job event delivered twice must not conflict with the entry of the first delivery
            if (!changeLogService.exists(instanceId, entry.getEntryId())) {
                changeLogService.appendBySlm(instanceId, entry);
            }
        } finally {
            // state and AAS follow the operation even if the log write failed
            updateProvenance(jobRun, successful);
        }
    }

    private static ChangeLogEntry copyWithDetails(ChangeLogEntry b, Map<String, String> details) {
        return new ChangeLogEntry(b.getEntryId(), b.getOccurredAt(), b.getAction(), b.getActor(), b.getRequestRef(),
                b.getChangeRequestId(), b.getModel(), b.getDiffRef(), b.getEvidenceRefs(), b.getApprovals(), b.getJobId(),
                b.getPolicy(), b.getFromVersion(), b.getToVersion(), b.getSummary(), details, b.getOrderId());
    }

    private void updateProvenance(ServiceJobRun jobRun, boolean successful) {
        var instanceId = jobRun.getServiceInstanceId();
        switch (jobRun.getCorrelationType()) {
            case ServiceJobRun.CORRELATION_TYPE_DEPLOY -> {
                var d = (org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun) jobRun;
                var si = d.getServiceInstance();
                if (successful) {
                    provenance.record(instanceId, si.getResourceId(), si.getServiceOfferingVersionId(),
                            InstanceProvenanceService.DEPLOYED, persistence.getOwnerGroups(instanceId));
                    aasHandler.ensureAas(instanceId);
                } else {
                    provenance.record(instanceId, si.getResourceId(), si.getServiceOfferingVersionId(),
                            InstanceProvenanceService.FAILED, List.of("/users/" + jobRun.getUserUuid()));
                }
            }
            case ServiceJobRun.CORRELATION_TYPE_UPDATE -> {
                if (successful && jobRun instanceof UpdateJobRun u) {
                    provenance.record(instanceId, u.getResourceId(), u.getServiceOfferingVersion().getId(),
                            InstanceProvenanceService.DEPLOYED, null);
                    aasHandler.ensureAas(instanceId);
                }
            }
            default -> {
                if (successful) {
                    provenance.record(instanceId, null, null, InstanceProvenanceService.UNDEPLOYED, null);
                }
            }
        }
    }

    private static org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder serviceOrder(ServiceJobRun jobRun) {
        if (jobRun instanceof UpdateJobRun u) return u.getServiceOrder();
        if (jobRun instanceof org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun d)
            return d.getServiceOrder();
        return null;
    }

    private static UUID orderId(ServiceJobRun jobRun) {
        var o = serviceOrder(jobRun);
        return o == null ? null : o.getId();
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
                    ctx.getSummary() != null ? ctx.getSummary() : base.getSummary(), details,
                    ctx.getOrderId() != null ? ctx.getOrderId() : base.getOrderId());
        }
        return base;
    }
}
