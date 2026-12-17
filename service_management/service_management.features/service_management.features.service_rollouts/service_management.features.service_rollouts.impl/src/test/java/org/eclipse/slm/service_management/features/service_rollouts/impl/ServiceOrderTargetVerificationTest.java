package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_rollouts.impl.ServiceRolloutTargetVerification.Outcome;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceOrderTargetVerificationTest {

    @Test
    void mapsTheVerificationStateOfTheOrder() throws Exception {
        var f = new RolloutTestFixture(1);
        var verification = new ServiceOrderTargetVerification(f.orderRepository);
        var instance = f.instances.get(0).getId();
        var update = f.addOrder(instance, f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);

        assertThat(verification.verificationOf(UUID.randomUUID()).outcome()).isEqualTo(Outcome.NONE);
        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.NONE);
        update.setVerificationState(VerificationState.PENDING);
        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.PENDING);
        update.setVerificationState(VerificationState.PASSED);
        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.PASSED);
        update.setVerificationState(VerificationState.INCONCLUSIVE);
        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.FAILED);
        update.setVerificationState(VerificationState.ABORTED);
        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.FAILED);
    }

    @Test
    void failedCheckIsRolledBackOnlyIfARollbackOrderFollows() throws Exception {
        var f = new RolloutTestFixture(1);
        var verification = new ServiceOrderTargetVerification(f.orderRepository);
        var instance = f.instances.get(0).getId();
        var update = f.addOrder(instance, f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
        update.setVerificationState(VerificationState.FAILED);

        assertThat(verification.verificationOf(update.getId()).outcome()).isEqualTo(Outcome.FAILED);

        var rollback = f.addOrder(instance, f.v1, ServiceOrderType.ROLLBACK, ServiceOrderResult.SUCCESSFULL);
        var result = verification.verificationOf(update.getId());
        assertThat(result.outcome()).isEqualTo(Outcome.ROLLED_BACK);
        assertThat(result.message()).contains(rollback.getId().toString());
    }
}
