package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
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

    private static final String PREPARE = "prepare:";
    private static final String ACTIVATE = "activate:";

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
    public String start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        if (request.activateJobId() != null) {
            this.firmwareUpdateJobService.activateFirmwareUpdate(request.activateJobId());
            return ACTIVATE + request.activateJobId();
        } else {
            return PREPARE + this.firmwareUpdateJobService.initFirmwareUpdate(job.getResourceIds().get(0), request.softwareNameplateId(),
                    DelayedJobToken.userIdOf(token), KeycloakTokenUtil.getToken(token));
        }
    }

    @Override
    public ResourceChangePlanStatus result(GatedResourceJob job) {
        var activate = job.getReference().startsWith(ACTIVATE);
        var updateId = UUID.fromString(job.getReference().substring((activate ? ACTIVATE : PREPARE).length()));
        var update = this.firmwareUpdateJobService.getFirmwareUpdateJobsOfResource(job.getResourceIds().get(0)).stream()
                .filter(candidate -> updateId.equals(candidate.getId())).findFirst();
        if (update.isEmpty()) {
            return ResourceChangePlanStatus.failed("The firmware update no longer exists");
        }
        var state = update.get().getState();
        return switch (state) {
            case CREATED, PREPARING, CANCELING -> ResourceChangePlanStatus.running(state.name());
            // the request to prepare ends here, activating is a request of its own
            case PREPARED, ACTIVATING -> activate ? ResourceChangePlanStatus.running(state.name())
                    : ResourceChangePlanStatus.succeeded();
            case ACTIVATED -> ResourceChangePlanStatus.succeeded();
            case CANCELED -> ResourceChangePlanStatus.canceled("The firmware update was cancelled");
            case FAILED -> ResourceChangePlanStatus.failed("The firmware update failed (" + update.get().getFailureReason()
                    + ")");
        };
    }
}
