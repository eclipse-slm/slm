package org.eclipse.slm.service_management.features.service_deployment.api.checks

/**
 * Generic, device-independent description of a repeated check by the CHECK action (playbook) of the capability that
 * hosts a service. The playbook succeeds if the condition is met and fails otherwise; what it checks is defined by
 * the capability and the free [parameters] (passed as playbook variables).
 *
 * @property mode how the callers evaluate repeated runs
 * @property parameters playbook variables for the CHECK action, free of any meaning for the core
 * @property intervalSeconds pause between two runs
 * @property windowMinutes observation window for [CheckMode.ALL_PASSED_DURING_WINDOW]
 * @property timeoutMinutes maximum waiting time for [CheckMode.UNTIL_PASSED]
 */
data class CheckSpec(
    val mode: CheckMode = CheckMode.UNTIL_PASSED,
    val parameters: Map<String, Any> = emptyMap(),
    val intervalSeconds: Int = 30,
    val windowMinutes: Int? = null,
    val timeoutMinutes: Int? = null
)
