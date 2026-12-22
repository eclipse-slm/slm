package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals.Approval;
import org.eclipse.slm.resource_management.common.jobguard.RestResourceChangeApprovals.ResourceChangeApproval;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RestResourceChangeApprovalsTest {

    private final UUID id = UUID.randomUUID();

    private Approval approval(UUID answeredId, String targetRef, boolean executing, boolean emergency) {
        return approval(answeredId, targetRef, "hash", executing, emergency);
    }

    private Approval approval(UUID answeredId, String targetRef, String hash, boolean executing, boolean emergency) {
        return RestResourceChangeApprovals.toApproval(
                new ResourceChangeApproval(answeredId, targetRef, hash, executing, emergency), this.id,
                "resource-job:1", "hash");
    }

    @Test
    void permitsOnlyTheTargetOfAnExecutingChangeRequest() {
        assertThat(approval(this.id, "resource-job:1", true, false)).isEqualTo(Approval.EXECUTING);
        assertThat(approval(this.id, "resource-job:1", true, true)).isEqualTo(Approval.EXECUTING_EMERGENCY);
        assertThat(approval(this.id, "resource-job:1", false, true)).isEqualTo(Approval.NONE);
        assertThat(approval(this.id, "resource-job:2", true, false)).isEqualTo(Approval.NONE);
        assertThat(approval(this.id, "resource-job:1", "other", true, false)).isEqualTo(Approval.NONE);
        assertThat(approval(this.id, "resource-job:1", null, true, false)).isEqualTo(Approval.NONE);
        assertThat(approval(this.id, null, true, false)).isEqualTo(Approval.NONE);
        assertThat(approval(UUID.randomUUID(), "resource-job:1", true, false)).isEqualTo(Approval.NONE);
    }
}
