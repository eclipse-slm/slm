package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The built-in rule, asked last: a class with {@code autoApprove} approves if all evidence passed, otherwise it
 * escalates to persons; every other class needs persons.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class RiskClassApprovalEvaluator implements ApprovalPolicyEvaluator {

    static final String APPROVER_REF_PREFIX = "risk-class:";

    @Override
    public ApprovalEvaluation evaluate(ChangeRequest changeRequest, RiskClass riskClass) {
        if (!riskClass.autoApprove()) {
            return new ApprovalEvaluation.RequireHuman(List.of());
        }
        if (changeRequest.allEvidencePassed()) {
            return new ApprovalEvaluation.AutoApprove(APPROVER_REF_PREFIX + riskClass.level(), null);
        }
        var notPassed = changeRequest.evidence().stream()
                .filter(e -> e.status() != EvidenceStatus.PASSED)
                .map(e -> "Evidence " + e.type() + " is " + e.status())
                .toList();
        return new ApprovalEvaluation.RequireHuman(notPassed);
    }
}
