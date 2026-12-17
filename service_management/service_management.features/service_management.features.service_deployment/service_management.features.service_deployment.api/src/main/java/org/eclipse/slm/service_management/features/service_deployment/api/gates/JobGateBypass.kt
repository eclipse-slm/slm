package org.eclipse.slm.service_management.features.service_deployment.api.gates

/**
 * Lets a job skip the production window, e.g. an emergency change request (executed by an admin, reviewed by a second
 * one afterwards). Asked on the thread that requests the job, before anything is queued; every implementation (Spring
 * bean) is asked, the first non-null answer wins. The skip is logged and sent as event GATE_BYPASSED with the reason.
 */
fun interface JobGateBypass {

    /** Why the job of the current request may skip the window (logged and sent), or null if it may not. */
    fun bypassReason(request: GatedJobRequest): String?
}

/**
 * What is about to be requested: the job type, its resource and instance, and the change request it runs for (from
 * the caller, may be null).
 */
data class GatedJobRequest(
    val type: GatedJobType,
    val resourceId: java.util.UUID,
    val serviceInstanceId: java.util.UUID?,
    val changeRequestId: java.util.UUID?
)
