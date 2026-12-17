package org.eclipse.slm.service_management.features.service_deployment.api.gates

/**
 * Extension point around waiting jobs (beans of this type are picked up by the service management), e.g. to run the
 * start of a job inside the context of the change request that authorised it, or to close that change request when
 * the job never starts.
 */
interface GatedJobLifecycle {

    /**
     * Called when the production window of [job] opened; must call [start] (directly or inside a context it sets up),
     * or refuse the start by throwing [GatedJobStartRefusedException] (the job ends as FAILED with its message).
     * Runs as system, outside the request that created the job.
     */
    @Throws(Exception::class)
    fun aroundStart(job: GatedServiceJob, start: GatedJobStart)

    /** Called after [job] ended without starting: TIMED_OUT, CANCELLED or FAILED (see [GatedServiceJob.state]). */
    fun onEndedWithoutStart(job: GatedServiceJob)
}

/** Starts the job built from a [GatedServiceJob]. */
fun interface GatedJobStart {
    @Throws(Exception::class)
    fun start()
}

/** Thrown by [GatedJobLifecycle.aroundStart] to refuse the start of a job; the message becomes its failure. */
class GatedJobStartRefusedException(message: String) : RuntimeException(message)
