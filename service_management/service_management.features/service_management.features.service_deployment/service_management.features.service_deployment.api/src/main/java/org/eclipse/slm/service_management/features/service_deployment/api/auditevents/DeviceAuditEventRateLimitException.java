package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

/** Too many events for the service instance in the current minute. Answered with HTTP 429 and Retry-After. */
public class DeviceAuditEventRateLimitException extends RuntimeException {

    private final long retryAfterSeconds;

    public DeviceAuditEventRateLimitException(int limitPerMinute, long retryAfterSeconds) {
        super("At most " + limitPerMinute + " audit events per minute are accepted for a service instance; retry in "
                + retryAfterSeconds + " s");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
