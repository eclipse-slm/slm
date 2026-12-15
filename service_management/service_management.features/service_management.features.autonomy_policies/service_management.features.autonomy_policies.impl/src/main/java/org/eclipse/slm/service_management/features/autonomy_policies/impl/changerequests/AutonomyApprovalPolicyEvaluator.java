package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyService;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Hooks the autonomy policies into the approval of change requests. Asked before the built-in risk class rule:
 * <ul>
 *   <li>no approved policy covers the target: abstain, the risk class rule decides;</li>
 *   <li>the change is within the envelope and autonomy is on: approve automatically as {@code policy:<id>@<version>},
 *   with the review deadline of the policy;</li>
 *   <li>otherwise: a person decides according to the risk class, and the reasons are shown on the change request.
 *   If the risk class itself approves automatically, the policy abstains: a policy only extends autonomy, it never
 *   restricts the baseline rules.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AutonomyApprovalPolicyEvaluator implements ApprovalPolicyEvaluator {

    private final AutonomyPolicyService service;

    public AutonomyApprovalPolicyEvaluator(AutonomyPolicyService service) {
        this.service = service;
    }

    @Override
    public ApprovalEvaluation evaluate(ChangeRequest changeRequest, RiskClass riskClass) {
        if (changeRequest.targetResourceId() == null && changeRequest.targetServiceInstanceId() == null) {
            return ApprovalEvaluation.abstain();
        }
        var proposal = toProposal(changeRequest);
        var result = service.evaluate(proposal, true);
        return switch (result.decision()) {
            case ABSTAIN -> ApprovalEvaluation.abstain();
            case AUTO_APPROVE -> {
                service.recordEvaluation(proposal, result);
                yield new ApprovalEvaluation.AutoApprove(result.approverRef(), result.reviewDueAt());
            }
            case REQUIRE_HUMAN -> {
                if (riskClass.autoApprove()) {
                    yield ApprovalEvaluation.abstain();
                }
                service.recordEvaluation(proposal, result);
                yield new ApprovalEvaluation.RequireHuman(List.copyOf(result.reasons()));
            }
        };
    }

    static ChangeProposal toProposal(ChangeRequest cr) {
        var changes = cr.changes() == null ? List.<ChangeProposal.Change>of() : cr.changes().stream()
                .map(c -> new ChangeProposal.Change(c.key(), c.oldValue(), c.newValue()))
                .toList();
        var evidence = cr.evidence() == null ? List.<ChangeProposal.Evidence>of() : cr.evidence().stream()
                .map(e -> new ChangeProposal.Evidence(e.type(), e.status() == null ? null : e.status().name(),
                        e.ref(), e.summary()))
                .toList();
        return new ChangeProposal(cr.id(), cr.targetResourceId(), cr.targetServiceInstanceId(), cr.riskClass(),
                changes, evidence);
    }
}
