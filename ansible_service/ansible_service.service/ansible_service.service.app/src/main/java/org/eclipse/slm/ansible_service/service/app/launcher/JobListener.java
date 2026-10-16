package org.eclipse.slm.ansible_service.service.app.launcher;

/**
 * Callbacks of a running job.
 *
 * <p>Contract (guaranteed by every {@link JobContainerLauncher}):
 * <ul>
 *     <li>Callbacks are invoked sequentially, never concurrently, in the order the job produced the output.</li>
 *     <li>Exceptions thrown by a listener are caught and logged by the launcher; they do not stop streaming and do
 *     not affect the job's outcome.</li>
 *     <li>No callback happens after {@link JobHandle#await()} has returned.</li>
 * </ul>
 */
public interface JobListener {

    /** A raw output line that is not a runner event (or any line, for diagnostics). */
    void onLogLine(String line);

    /** A parsed ansible-runner event. */
    void onEvent(RunnerEvent event);
}
