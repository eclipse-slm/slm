package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJob;

import java.util.List;
import java.util.UUID;

public interface FirmwareUpdateJobService {

    List<FirmwareUpdateJob> getFirmwareUpdateJobsOfResource(UUID resourceId);

    /** @return id of the new firmware update job */
    UUID initFirmwareUpdate(UUID resourceId, String softwareNameplateId, String userId, String accessToken) throws Exception;

    void activateFirmwareUpdate(UUID firmwareUpdateJobId) throws Exception;

    void cancelFirmwareUpdate(UUID firmwareUpdateJobId) throws Exception;

}
