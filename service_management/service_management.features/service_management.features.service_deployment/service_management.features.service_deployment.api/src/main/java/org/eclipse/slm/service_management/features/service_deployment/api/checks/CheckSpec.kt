package org.eclipse.slm.service_management.features.service_deployment.api.checks

/**
 * Generic, device-independent description of a check by the CHECK action (playbook) of the capability that hosts a
 * service. The playbook succeeds if the condition is met and fails otherwise; what it checks is defined by the
 * capability and the free [parameters] (passed as playbook variables). Callers that repeat a check (interval,
 * window, timeout) keep that logic themselves.
 *
 * @property parameters playbook variables for the CHECK action, free of any meaning for the core
 */
data class CheckSpec(
    val parameters: Map<String, Any> = emptyMap()
)
