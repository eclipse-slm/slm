package org.eclipse.slm.resource_management.features.production_windows.jobs;

/** Rights, change control or window of a job could not be checked: the job must not start, asking again later may help. */
public class JobCheckUnavailableException extends RuntimeException {

    public JobCheckUnavailableException(String message) {
        super(message);
    }
}
