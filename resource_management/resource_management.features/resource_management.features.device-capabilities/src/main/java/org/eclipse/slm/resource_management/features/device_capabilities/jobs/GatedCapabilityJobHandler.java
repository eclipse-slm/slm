package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobHandler;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Installs and uninstalls capabilities whose job waited for the production window of the resource. */
@Component
public class GatedCapabilityJobHandler implements GatedResourceJobHandler {

    /** Request of the job; for an uninstall only the capability is set. */
    public record Request(UUID capabilityId, boolean forceInstall, String fullPathOwnerGroupId,
                          Map<String, String> configParameters) {

        public static Request uninstall(UUID capabilityId) {
            return new Request(capabilityId, false, null, Map.of());
        }
    }

    private static final String LEFTOVER_REMOVED = "leftover-removed";

    private final CapabilityJobService capabilityJobService;
    private final ResourceJobGate gate;

    public GatedCapabilityJobHandler(CapabilityJobService capabilityJobService, ResourceJobGate gate) {
        this.capabilityJobService = capabilityJobService;
        this.gate = gate;
    }

    @Override
    public Set<ResourceJobKind> kinds() {
        return Set.of(ResourceJobKind.CAPABILITY_INSTALL, ResourceJobKind.CAPABILITY_UNINSTALL);
    }

    @Override
    public String start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        var resourceId = job.getResourceIds().get(0);
        if (job.getKind() == ResourceJobKind.CAPABILITY_UNINSTALL) {
            var installed = this.lastJobOf(resourceId, request.capabilityId())
                    .filter(last -> !CapabilityJobState.getEndStates().contains(last.getState())).isPresent();
            this.capabilityJobService.uninstallCapability(token, resourceId, request.capabilityId());
            if (!installed) {
                return LEFTOVER_REMOVED; // no job was needed
            }
        } else {
            this.capabilityJobService.initCapabilityJob(token, resourceId, request.capabilityId(), false,
                    request.configParameters(), request.forceInstall(), request.fullPathOwnerGroupId());
        }
        return request.capabilityId().toString();
    }

    @Override
    public ResourceChangePlanStatus result(GatedResourceJob job) {
        if (LEFTOVER_REMOVED.equals(job.getReference())) {
            return ResourceChangePlanStatus.succeeded();
        }
        var uninstall = job.getKind() == ResourceJobKind.CAPABILITY_UNINSTALL;
        var last = this.lastJobOf(job.getResourceIds().get(0), UUID.fromString(job.getReference()));
        if (last.isEmpty()) {
            return uninstall ? ResourceChangePlanStatus.succeeded()
                    : ResourceChangePlanStatus.failed("The capability job no longer exists");
        }
        return switch (last.get().getState()) {
            case CREATED, INSTALLING, UNINSTALLING -> ResourceChangePlanStatus.running(last.get().getState().name());
            case INSTALLED -> uninstall ? ResourceChangePlanStatus.failed("The capability is still installed")
                    : ResourceChangePlanStatus.succeeded();
            // uninstalled meanwhile: the install had succeeded
            case UNINSTALLED -> ResourceChangePlanStatus.succeeded();
            case FAILED -> ResourceChangePlanStatus.failed("The capability job failed, see its log");
        };
    }

    private Optional<CapabilityJob> lastJobOf(UUID resourceId, UUID capabilityId) {
        return this.capabilityJobService.getCapabilityJobsOfResource(resourceId).stream()
                .filter(job -> capabilityId.equals(job.getCapabilityId()))
                .max(Comparator.comparing(CapabilityJob::getCreatedAt));
    }
}
