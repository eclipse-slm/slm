package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Global settings of the change control. {@code enabledGlobally}: every resource is under change control unless a
 * resource setting says otherwise. {@code executeOnApproval}: an approved change request is executed right away with
 * the token of the last approver, otherwise someone with access starts it ({@code POST .../execute}).
 * {@code defaultRiskClass}: risk class of a request without one.
 */
public record ChangeControlSettings(boolean enabledGlobally, boolean executeOnApproval, int defaultRiskClass) {
}
