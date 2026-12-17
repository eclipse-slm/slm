package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyService;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * A change request approved by an autonomy policy does not start any more once autonomy was switched off (policy level
 * or global level) or the policy was revoked after the approval, e.g. while its job waits for a production window.
 * Approvals of persons and the rollback rule are not affected.
 */
@Component
public class PolicyApprovalValidity implements ApprovalValidity {

    private final AutonomyPolicyService service;

    public PolicyApprovalValidity(AutonomyPolicyService service) {
        this.service = service;
    }

    @Override
    public Optional<String> revokedReason(ChangeRequest changeRequest) {
        var approvals = changeRequest.approvals() == null ? List.<org.eclipse.slm.service_management.features.change_requests.api.Approval>of()
                : changeRequest.approvals();
        for (var approval : approvals) {
            if (approval.approverType() != ApproverType.POLICY || approval.decision() != ApprovalDecision.APPROVED) {
                continue;
            }
            var policyId = AutonomyPolicy.policyIdOfApproverRef(approval.approverRef());
            if (policyId == null) {
                continue;   // another kind of rule
            }
            var reason = service.approvalNoLongerHolds(policyId, versionOf(approval.approverRef()));
            if (reason.isPresent()) {
                return reason;
            }
        }
        return Optional.empty();
    }

    private static Integer versionOf(String approverRef) {
        try {
            return Integer.valueOf(approverRef.substring(approverRef.lastIndexOf('@') + 1));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
