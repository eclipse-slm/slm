package org.eclipse.slm.service_management.features.service_deployment.api.checks

/**
 * Result of one check run. [FAILED]: the check ran and its condition is not met (playbook failed). [ERROR]: no
 * statement possible (job timed out or was canceled, could not be submitted, no result in time); callers decide
 * whether this counts like a failure.
 */
enum class CheckResult {
    PASSED,
    FAILED,
    ERROR
}
