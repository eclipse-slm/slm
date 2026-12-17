package org.eclipse.slm.service_management.features.autonomy_policies.api;

/**
 * Request to switch the autonomy level. Lowering is the kill switch; the reason is recorded in the audit log.
 */
public record AutonomyLevelUpdate(AutonomyLevel level, String reason) {
}
