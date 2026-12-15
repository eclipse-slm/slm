package org.eclipse.slm.service_management.features.service_deployment.api.checks

/** How the results of repeated checks are evaluated by the caller (see CheckRunner for the single execution). */
enum class CheckMode {
    /** Check until it passes once or the timeout is reached (e.g. wait for a condition before a deployment). */
    UNTIL_PASSED,

    /** Every check during the observation window has to pass (e.g. verification after a deployment). */
    ALL_PASSED_DURING_WINDOW
}
