package org.eclipse.slm.service_management.features.change_requests.api.spi;

/**
 * What an action handler knows about the execution of a change request that is still EXECUTING (see
 * {@link ChangeRequestActionHandler#executionStatus}); used to finish executions whose result never arrived, e.g.
 * after a restart of the service management.
 *
 * @param jobId  job the status refers to (may be null)
 * @param detail why, for the log of the change request
 */
public record ExecutionStatus(Progress progress, String jobId, String detail) {

    public enum Progress {
        /** A job of the change request runs or waits (e.g. for a production window). */
        RUNNING,
        /** The job finished successfully, but its result was not taken over. */
        SUCCEEDED,
        /** The job failed, but its result was not taken over. */
        FAILED,
        /** Neither a running nor a finished job is known: the result is lost. */
        LOST
    }

    public static ExecutionStatus running(String jobId) {
        return new ExecutionStatus(Progress.RUNNING, jobId, null);
    }

    public static ExecutionStatus lost(String detail) {
        return new ExecutionStatus(Progress.LOST, null, detail);
    }
}
