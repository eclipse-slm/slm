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
 *     <li>Listeners must not block indefinitely: {@link JobHandle#await()} waits for a running callback to return,
 *     and a blocked callback also stalls the delivery of further output.</li>
 *     <li>After a broken output stream was re-opened, already delivered output is skipped, so each event and line is
 *     delivered at most once.</li>
 * </ul>
 */
public interface JobListener {

    /** A raw output line that is not a runner event (or any line, for diagnostics). */
    void onLogLine(String line);

    /** A parsed ansible-runner event. */
    void onEvent(RunnerEvent event);
}
