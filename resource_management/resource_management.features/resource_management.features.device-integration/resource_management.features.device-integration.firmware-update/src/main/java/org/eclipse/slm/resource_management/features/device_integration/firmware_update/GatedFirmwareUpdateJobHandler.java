package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobHandler;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/** Starts and activates firmware updates that waited for the production window of the device. */
@Component
public class GatedFirmwareUpdateJobHandler implements GatedResourceJobHandler {

    /** Either the firmware to prepare ({@code softwareNameplateId}) or the prepared update to activate. */
    public record Request(String softwareNameplateId, UUID activateJobId) {
    }

    private final FirmwareUpdateJobService firmwareUpdateJobService;
    private final ResourceJobGate gate;

    public GatedFirmwareUpdateJobHandler(FirmwareUpdateJobService firmwareUpdateJobService, ResourceJobGate gate) {
        this.firmwareUpdateJobService = firmwareUpdateJobService;
        this.gate = gate;
    }

    @Override
    public Set<ResourceJobKind> kinds() {
        return Set.of(ResourceJobKind.FIRMWARE_UPDATE);
    }

    @Override
    public void start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        if (request.activateJobId() != null) {
            this.firmwareUpdateJobService.activateFirmwareUpdate(request.activateJobId());
        } else {
            this.firmwareUpdateJobService.initFirmwareUpdate(job.getResourceIds().get(0), request.softwareNameplateId(),
                    DelayedJobToken.userIdOf(token), KeycloakTokenUtil.getToken(token));
        }
    }
}
