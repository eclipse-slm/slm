package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

/**
 * Rule of a service offering version: after an update to this version the CHECK action of the capability hosting the
 * service is run repeatedly during an observation window; if a check fails, the service is rolled back to the
 * previous version automatically. The core knows nothing about what is checked: [parameters] are passed to the check
 * playbook as variables.
 *
 * @property parameters playbook variables for the CHECK action
 * @property windowMinutes observation window after the update; all checks have to pass
 * @property intervalSeconds pause between two checks
 *
 * A check that could not run (result ERROR, e.g. unreachable or timed out) never rolls back: the version is then
 * recorded as not verified and the owners are notified.
 */
data class PostDeploymentCheckRule(
    val parameters: Map<String, Any> = emptyMap(),
    val windowMinutes: Int = 10,
    val intervalSeconds: Int = 30
)
