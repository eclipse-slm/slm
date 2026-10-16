package org.eclipse.slm.ansible_service.service.app.launcher;

/** Callbacks of a running job. Called from the launcher's streaming thread. */
public interface JobListener {

    void onLogLine(String line);

    void onEvent(RunnerEvent event);
}
