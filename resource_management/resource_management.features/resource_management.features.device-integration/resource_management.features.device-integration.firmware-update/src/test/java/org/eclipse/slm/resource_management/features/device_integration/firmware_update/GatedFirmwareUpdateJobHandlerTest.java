package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus.Progress;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJob;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJobState;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatedFirmwareUpdateJobHandlerTest {

    private final FirmwareUpdateJobService service = mock(FirmwareUpdateJobService.class);
    private final UUID resourceId = UUID.randomUUID();
    private final UUID updateId = UUID.randomUUID();

    private Progress result(String step, FirmwareUpdateJobState state) {
        var update = new FirmwareUpdateJob(updateId, resourceId, "driver", "nameplate", "user-1");
        update.setState(state);
        when(service.getFirmwareUpdateJobsOfResource(resourceId)).thenReturn(List.of(update));
        var job = new GatedResourceJob(UUID.randomUUID());
        job.setKind(ResourceJobKind.FIRMWARE_UPDATE);
        job.setResourceIds(List.of(resourceId));
        job.setReference(step + updateId);
        return new GatedFirmwareUpdateJobHandler(service, null).result(job).progress();
    }

    @Test
    void preparingAndActivatingEndAtTheirOwnStep() {
        assertThat(result("prepare:", FirmwareUpdateJobState.PREPARING)).isEqualTo(Progress.RUNNING);
        assertThat(result("prepare:", FirmwareUpdateJobState.PREPARED)).isEqualTo(Progress.SUCCEEDED);
        assertThat(result("activate:", FirmwareUpdateJobState.PREPARED)).isEqualTo(Progress.RUNNING);
        assertThat(result("activate:", FirmwareUpdateJobState.ACTIVATED)).isEqualTo(Progress.SUCCEEDED);
        assertThat(result("activate:", FirmwareUpdateJobState.FAILED)).isEqualTo(Progress.FAILED);
        assertThat(result("prepare:", FirmwareUpdateJobState.CANCELED)).isEqualTo(Progress.CANCELED);
    }
}
