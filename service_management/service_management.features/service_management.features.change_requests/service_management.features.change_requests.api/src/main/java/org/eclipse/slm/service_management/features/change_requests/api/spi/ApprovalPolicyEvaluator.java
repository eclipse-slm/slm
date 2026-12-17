package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;

/**
 * Decides on submission whether a change request is approved without a person. All beans are asked in their
 * {@link org.springframework.core.annotation.Order}; the first result other than
 * {@link ApprovalEvaluation.Abstain} counts. The built-in evaluator of the risk classes comes last. Never called for
 * risk classes agents may not propose when the requester is an agent.
 */
public interface ApprovalPolicyEvaluator {

    ApprovalEvaluation evaluate(ChangeRequest changeRequest, RiskClass riskClass);
}
