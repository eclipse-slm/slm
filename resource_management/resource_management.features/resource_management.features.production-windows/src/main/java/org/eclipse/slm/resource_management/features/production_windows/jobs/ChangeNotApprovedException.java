package org.eclipse.slm.resource_management.features.production_windows.jobs;

/** The change request of a plan does not permit a job: do not start it, asking again later will not help. */
public class ChangeNotApprovedException extends RuntimeException {

    public ChangeNotApprovedException(String message) {
        super(message);
    }
}
