package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChangeRequestActionOfTest {

    @Test
    void rollbackRunsAreRollbacksForChangeControl() {
        var rollback = mock(UpdateJobRun.class);
        when(rollback.isRollback()).thenReturn(true);
        var update = mock(UpdateJobRun.class);
        when(update.isRollback()).thenReturn(false);

        assertThat(AbstractServiceDeploymentHandler.changeRequestActionOf(rollback)).isEqualTo(ChangeRequestAction.ROLLBACK);
        assertThat(AbstractServiceDeploymentHandler.changeRequestActionOf(update)).isEqualTo(ChangeRequestAction.UPDATE);
    }

    @Test
    void otherRunsAreNotChecked() {
        assertThat(AbstractServiceDeploymentHandler.changeRequestActionOf(mock(ServiceJobRun.class))).isNull();
    }
}
