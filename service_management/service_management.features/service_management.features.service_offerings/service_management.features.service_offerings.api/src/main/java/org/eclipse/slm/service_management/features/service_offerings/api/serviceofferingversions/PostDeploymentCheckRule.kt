package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

/**
 * Rule of a service offering version: after an update to this version the CHECK action of the capability hosting the
 * service is run repeatedly during an observation window; if a check fails, the service is rolled back to the
 * previous version automatically. The core knows nothing about what is checked: [parameters] are passed to the check
 * playbook as variables.
 *
 * @property parameters playbook variables for the CHECK action
 * @property windowMinutes observation window after the update (1 to 1440); the last check has to pass
 * @property intervalSeconds pause between two checks
 *
 * A check that could not run (result ERROR, e.g. unreachable or timed out) never rolls back: the version is then
 * recorded as not verified and the owners are notified.
 */
data class PostDeploymentCheckRule(
    val parameters: Map<String, Any> = emptyMap(),
    val windowMinutes: Int = 10,
    val intervalSeconds: Int = 30
) {
    init {
        require(windowMinutes in 1..MAX_WINDOW_MINUTES) { "windowMinutes must be between 1 and $MAX_WINDOW_MINUTES" }
        require(intervalSeconds in 1..MAX_INTERVAL_SECONDS) { "intervalSeconds must be between 1 and $MAX_INTERVAL_SECONDS" }
    }

    companion object {
        const val MAX_WINDOW_MINUTES = 1440
        const val MAX_INTERVAL_SECONDS = 3600
    }
}
