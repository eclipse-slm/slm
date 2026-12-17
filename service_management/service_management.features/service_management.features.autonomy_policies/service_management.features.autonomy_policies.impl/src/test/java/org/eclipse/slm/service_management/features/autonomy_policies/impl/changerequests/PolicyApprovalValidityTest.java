package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyService;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PolicyApprovalValidityTest {

    @Test
    void onlyPolicyApprovalsAreChecked() {
        var service = mock(AutonomyPolicyService.class);
        var validity = new PolicyApprovalValidity(service);
        var policy = UUID.randomUUID();

        var byPerson = ChangeRequestAdapterTest.changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null);
        assertThat(validity.revokedReason(byPerson)).isEmpty();
        var byRule = ChangeRequestAdapterTest.changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null,
                ChangeRequestAdapterTest.policyApproval("rule:rollback-needs-no-approval:previous-version"));
        assertThat(validity.revokedReason(byRule)).isEmpty();
        verifyNoInteractions(service);

        var byPolicy = ChangeRequestAdapterTest.changeRequest(UUID.randomUUID(), ReviewStatus.PENDING, null,
                ChangeRequestAdapterTest.policyApproval("policy:" + policy + "@4"));
        when(service.approvalNoLongerHolds(any(), any())).thenReturn(Optional.of("switched off"));
        assertThat(validity.revokedReason(byPolicy)).contains("switched off");
        verify(service).approvalNoLongerHolds(eq(policy), eq(4));
    }
}
