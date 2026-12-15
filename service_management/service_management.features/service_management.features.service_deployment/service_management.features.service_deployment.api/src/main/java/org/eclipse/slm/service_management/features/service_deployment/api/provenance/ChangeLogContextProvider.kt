package org.eclipse.slm.service_management.features.service_deployment.api.provenance

/**
 * SPI: lets other modules (e.g. change requests) supply the context of a job (trigger, model, diff, evidence,
 * approvals, policy, ...), so that the change log entry the SLM writes at the end of the job is complete. The
 * entry is append-only, therefore the context has to be available before the job ends.
 *
 * Only the context fields of the returned entry are used (actor, requestRef, changeRequestId, model, diffRef,
 * evidenceRefs, approvals, policy, details); entryId, action, jobId, versions and timestamps are set by the SLM.
 */
fun interface ChangeLogContextProvider {
    fun contextForJob(jobId: String): ChangeLogEntry?
}
