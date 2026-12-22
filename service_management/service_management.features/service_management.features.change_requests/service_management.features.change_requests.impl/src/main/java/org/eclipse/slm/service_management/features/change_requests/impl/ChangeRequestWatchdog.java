package org.eclipse.slm.service_management.features.change_requests.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Periodic checks of the change requests: executions whose result never arrives (see
 * {@link ChangeRequestService#checkExecutions}) and overdue reviews of emergency and local changes (see
 * {@link ChangeRequestService#markOverdueReviews}). Single replica of the service management, like the job
 * events.
 */
@Component
class ChangeRequestWatchdog {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeRequestWatchdog.class);

    private final ChangeRequestService changeRequestService;

    private final Duration executionGrace;

    private final Duration executionTimeout;

    /** Durations in ISO-8601, e.g. PT5M; a timeout of PT0S switches the timeout off. */
    ChangeRequestWatchdog(ChangeRequestService changeRequestService,
                          @Value("${service-management.change-requests.execution-grace:PT5M}") String executionGrace,
                          @Value("${service-management.change-requests.execution-timeout:PT24H}") String executionTimeout) {
        this.changeRequestService = changeRequestService;
        this.executionGrace = Duration.parse(executionGrace);
        this.executionTimeout = Duration.parse(executionTimeout);
    }

    @Scheduled(fixedDelayString = "${service-management.change-requests.watchdog-interval-ms:60000}",
            initialDelayString = "${service-management.change-requests.watchdog-interval-ms:60000}")
    void check() {
        try {
            var finished = this.changeRequestService.checkExecutions(this.executionGrace, this.executionTimeout);
            if (finished > 0) {
                LOG.info("Execution watchdog finished {} change request(s)", finished);
            }
        } catch (RuntimeException e) {
            LOG.error("Execution watchdog of change requests failed ({})", e.getClass().getSimpleName(), e);
        }
        try {
            this.changeRequestService.checkPlannedChanges();
        } catch (RuntimeException e) {
            LOG.error("Check of the planned changes failed ({})", e.getClass().getSimpleName(), e);
        }
        try {
            this.changeRequestService.markOverdueReviews();
        } catch (RuntimeException e) {
            LOG.error("Check of overdue reviews failed ({})", e.getClass().getSimpleName(), e);
        }
    }
}
