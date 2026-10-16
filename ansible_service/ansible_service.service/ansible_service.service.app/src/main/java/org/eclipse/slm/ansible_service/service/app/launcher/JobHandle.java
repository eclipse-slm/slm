package org.eclipse.slm.ansible_service.service.app.launcher;

/** Handle of a job started or re-attached by a {@link JobContainerLauncher}. */
public interface JobHandle {

    enum Outcome { COMPLETED, TIMED_OUT, CANCELED }

    /**
     * Result of a job.
     *
     * @param outcome  how the job ended
     * @param exitCode the container's exit code for {@link Outcome#COMPLETED}; {@code -1} for
     *                 {@link Outcome#TIMED_OUT} and {@link Outcome#CANCELED}
     */
    record Result(Outcome outcome, int exitCode) {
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
     *     <li>If the calling thread is interrupted while waiting, the job is canceled, the thread's interrupt flag is
     *     restored and a {@link Outcome#CANCELED} result is returned.</li>
     * </ul>
     */
    Result await();

    /**
     * Requests cancellation of the job. Idempotent and thread-safe; may be called from another thread while
     * {@link #await()} blocks, which then returns {@link Outcome#CANCELED} (unless the job already completed or timed
     * out). A no-op after {@link #await()} has returned.
     */
    void cancel();
}
