package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Global settings of the change control. {@code enabledGlobally}: every resource is under change control unless a
 * resource setting says otherwise. {@code executeOnApproval}: an approved change request is executed right away,
 * otherwise someone with access starts it ({@code POST .../execute}). {@code defaultRiskClass}: risk class of a
 * request without one, and the lowest class a requester other than an administrator can choose.
 * {@code approvalValidityHours}: an approval that is not executed within this time expires (0 = never).
 * {@code agentRollbacksPerDay}: approval-free rollbacks of agents per service instance and 24 hours.
 */
public record ChangeControlSettings(boolean enabledGlobally, boolean executeOnApproval, int defaultRiskClass,
                                    int approvalValidityHours, int agentRollbacksPerDay) {
}
