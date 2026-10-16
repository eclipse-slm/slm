package org.eclipse.slm.ansible_service.service.app.launcher;

public interface JobHandle {

    enum Outcome { COMPLETED, TIMED_OUT, CANCELED }

    record Result(Outcome outcome, int exitCode) {
    }

    String containerId();

    /** Blocks until the container finished, was canceled or timed out. Removes the container afterwards. */
    Result await();

    void cancel();
}
