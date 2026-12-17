package org.eclipse.slm.service_management.features.autonomy_policies.api;

/**
 * What happens when an automatically approved change has not been reviewed by a human within the review window.
 */
public enum OverdueReviewAction {

    /** Set the autonomy level to {@link AutonomyLevel#PROPOSE_ONLY} and notify the reviewers (default). */
    LOWER_TO_PROPOSE_ONLY,

    /** Only notify the reviewers, keep the autonomy level. */
    NOTIFY_ONLY
}
