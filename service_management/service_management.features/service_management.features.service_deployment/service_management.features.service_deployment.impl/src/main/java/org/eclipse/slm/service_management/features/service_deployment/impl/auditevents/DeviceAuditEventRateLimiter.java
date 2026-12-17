package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventRateLimitException;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window rate limit of submitted events per service instance and minute. Kept in memory: Service Management runs
 * as a single replica (see service-management.deployment in application.yml).
 */
class DeviceAuditEventRateLimiter {

    private record Window(long minute, int count) { }

    private final Clock clock;
    private final ConcurrentHashMap<UUID, Window> windows = new ConcurrentHashMap<>();

    DeviceAuditEventRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * Counts the events against the limit of the current minute.
     *
     * @throws DeviceAuditEventRateLimitException     if they do not fit; nothing is counted then
     * @throws DeviceAuditEventBatchTooLargeException if the batch alone exceeds the limit (it would never fit)
     */
    void acquire(UUID serviceInstanceId, int events, int limitPerMinute) {
        if (limitPerMinute <= 0 || events == 0) {
            return;
        }
        if (events > limitPerMinute) {
            throw new DeviceAuditEventBatchTooLargeException("Batch has " + events + " events, but at most "
                    + limitPerMinute + " are accepted per minute and service instance; split it");
        }
        var nowMillis = this.clock.millis();
        var minute = nowMillis / 60_000;
        var rejected = new boolean[1];
        this.windows.compute(serviceInstanceId, (id, window) -> {
            var current = window == null || window.minute() != minute ? new Window(minute, 0) : window;
            if (current.count() + events > limitPerMinute) {
                rejected[0] = true;
                return current;
            }
            return new Window(minute, current.count() + events);
        });
        if (rejected[0]) {
            var retryAfterSeconds = Math.max(1, ((minute + 1) * 60_000 - nowMillis + 999) / 1000);
            throw new DeviceAuditEventRateLimitException(limitPerMinute, retryAfterSeconds);
        }
    }
}
