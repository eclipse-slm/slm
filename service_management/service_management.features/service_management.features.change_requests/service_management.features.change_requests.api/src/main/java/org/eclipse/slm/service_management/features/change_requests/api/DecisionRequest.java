package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Body of approve / reject. {@code riskClass}: an approver may raise the risk class (never lower it); the request then
 * needs the approvals of the higher class.
 */
public record DecisionRequest(String comment, Integer riskClass) {
}
