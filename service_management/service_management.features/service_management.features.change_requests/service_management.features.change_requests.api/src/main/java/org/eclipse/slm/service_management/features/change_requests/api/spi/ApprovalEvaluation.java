package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.time.Instant;
import java.util.List;

/** Result of an {@link ApprovalPolicyEvaluator}. */
public sealed interface ApprovalEvaluation {

    /**
     * Approve without a person. {@code approverRef} names the rule (e.g. {@code policy:<id>@<version>}); with
     * {@code reviewDueAt} a person has to review the change until then (review status PENDING), otherwise no review.
     */
    record AutoApprove(String approverRef, Instant reviewDueAt, String comment) implements ApprovalEvaluation {
        public AutoApprove(String approverRef, Instant reviewDueAt) {
            this(approverRef, reviewDueAt, null);
        }
    }

    /** Persons have to approve according to the risk class; the reasons are shown on the change request. */
    record RequireHuman(List<String> reasons) implements ApprovalEvaluation {
    }

    /** No opinion: the next evaluator decides. */
    record Abstain() implements ApprovalEvaluation {
    }

    static ApprovalEvaluation abstain() {
        return new Abstain();
    }
}
