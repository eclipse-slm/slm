package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobHandler;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.springframework.stereotype.Component;

import java.util.Map;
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
    public void start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        var resourceId = job.getResourceIds().get(0);
        if (job.getKind() == ResourceJobKind.CAPABILITY_UNINSTALL) {
            this.capabilityJobService.uninstallCapability(token, resourceId, request.capabilityId());
        } else {
            this.capabilityJobService.initCapabilityJob(token, resourceId, request.capabilityId(), false,
                    request.configParameters(), request.forceInstall(), request.fullPathOwnerGroupId());
        }
    }
}
