package org.eclipse.slm.resource_management.common.change_plans;

/**
 * How far an approved plan is.
 *
 * @param detail why, for users; may be null
 */
public record ResourceChangePlanStatus(Progress progress, String detail) {

    public enum Progress {
        /** Not finished: waits (e.g. for approval, a production window or its scheduled time) or runs. */
        RUNNING,
        SUCCEEDED,
        /** Failed, also in part. */
        FAILED,
        CANCELED
    }

    public static ResourceChangePlanStatus running(String detail) {
        return new ResourceChangePlanStatus(Progress.RUNNING, detail);
    }

    public static ResourceChangePlanStatus succeeded() {
        return new ResourceChangePlanStatus(Progress.SUCCEEDED, null);
    }

    public static ResourceChangePlanStatus failed(String detail) {
        return new ResourceChangePlanStatus(Progress.FAILED, detail);
    }

    public static ResourceChangePlanStatus canceled(String detail) {
        return new ResourceChangePlanStatus(Progress.CANCELED, detail);
    }
}
