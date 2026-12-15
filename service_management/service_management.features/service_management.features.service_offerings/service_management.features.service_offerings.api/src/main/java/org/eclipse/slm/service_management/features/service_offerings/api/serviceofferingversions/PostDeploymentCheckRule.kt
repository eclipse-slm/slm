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
 * @property rollbackOnError whether a check with result ERROR (e.g. unreachable, timed out) also rolls back
 */
data class PostDeploymentCheckRule(
    val parameters: Map<String, Any> = emptyMap(),
    val windowMinutes: Int = 10,
    val intervalSeconds: Int = 30,
    val rollbackOnError: Boolean = false
)
