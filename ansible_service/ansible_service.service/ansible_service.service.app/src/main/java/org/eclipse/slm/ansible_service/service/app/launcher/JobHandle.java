package org.eclipse.slm.ansible_service.service.app.launcher;

/**
 * Handle of a job started or re-attached by a {@link JobContainerLauncher}.
 *
 * <p><b>Callers must call {@link #await()} on every handle</b> obtained from
 * {@link JobContainerLauncher#start} or {@link JobContainerLauncher#reattach} (to abandon a job: {@link #cancel()},
 * then {@link #await()}). Only {@link #await()} releases the job's resources: until it is called, the thread following
 * the job's output keeps running and the job's container is not removed (it keeps its output until then).
 */
public interface JobHandle {

    enum Outcome { COMPLETED, TIMED_OUT, CANCELED }

    /**
     * Result of a job.
     *
     * @param outcome     how the job ended
     * @param exitCode    the container's exit code for {@link Outcome#COMPLETED}; {@code -1} for
     *                    {@link Outcome#TIMED_OUT} and {@link Outcome#CANCELED}, and for {@link Outcome#COMPLETED} if
     *                    the container disappeared (e.g. was removed externally) before its exit code could be read
     * @param logComplete whether the job's complete output was delivered to the {@link JobListener}; {@code false} if
     *                    the output could not be followed to its end (e.g. the log stream broke and could not be
     *                    re-opened, the container disappeared, or {@link #await()} was interrupted), so events such as
     *                    the final stats may be missing
     */
    record Result(Outcome outcome, int exitCode, boolean logComplete) {

        /** A result whose output was delivered completely. */
        public Result(Outcome outcome, int exitCode) {
            this(outcome, exitCode, true);
        }
    }

    String containerId();

    /**
     * Blocks until the job finished, was canceled or timed out.
     *
     * <ul>
     *     <li>Single use: must be called at most once per handle.</li>
     *     <li>Returns only after the last {@link JobListener} callback has completed; no further callbacks happen
     *     afterwards.</li>
     *     <li>Releases all resources of the job before returning (Docker: the container is removed).</li>
     *     <li>{@link Result#exitCode()} is {@code -1} for {@link Outcome#TIMED_OUT} and {@link Outcome#CANCELED}.</li>
     *     <li>Does not throw if the job's container disappeared (e.g. was removed externally): the result is then
     *     {@link Outcome#COMPLETED} (or {@link Outcome#CANCELED} if a cancel was requested) with exit code {@code -1}
     *     and {@link Result#logComplete()} {@code false}.</li>
     *     <li>Interrupted output streams are re-opened and continued without duplicates; if the output cannot be
     *     followed to its end, {@link Result#logComplete()} is {@code false}.</li>
     *     <li>If the job's state cannot be determined once its deadline has passed (e.g. the launcher backend is
     *     unreachable), the result is {@link Outcome#TIMED_OUT} (the job is stopped if possible), even if the job
     *     may in fact have exited before.</li>
     *     <li>If the calling thread is interrupted while waiting, the job is canceled, the thread's interrupt flag is
     *     restored and a {@link Outcome#CANCELED} result is returned.</li>
     * </ul>
     */
    Result await();

    /**
     * Requests cancellation of the job. Idempotent and thread-safe; may be called from another thread while
     * {@link #await()} blocks, which then returns {@link Outcome#CANCELED} (unless the job already completed or timed
     * out). A no-op after {@link #await()} has returned. If the stop request fails (e.g. the launcher backend is
     * unreachable), a later call retries it.
     */
    void cancel();
}
