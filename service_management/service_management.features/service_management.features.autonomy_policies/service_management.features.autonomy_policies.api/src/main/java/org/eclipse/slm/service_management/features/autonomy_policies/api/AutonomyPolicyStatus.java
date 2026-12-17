package org.eclipse.slm.service_management.features.autonomy_policies.api;

/**
 * Lifecycle of one version of an autonomy policy. Only a {@link #DRAFT} can be changed; once approved, a version is
 * immutable. Approving a new version supersedes the previously approved one.
 */
public enum AutonomyPolicyStatus {
    DRAFT,
    APPROVED,
    SUPERSEDED,
    REVOKED
}
