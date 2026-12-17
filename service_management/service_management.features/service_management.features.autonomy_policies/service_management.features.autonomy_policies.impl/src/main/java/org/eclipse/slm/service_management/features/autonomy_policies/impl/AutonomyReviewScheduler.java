package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodically handles automatic approvals whose review deadline has passed. */
@Component
@EnableScheduling
public class AutonomyReviewScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(AutonomyReviewScheduler.class);

    private final AutonomyPolicyService service;

    public AutonomyReviewScheduler(AutonomyPolicyService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${service-management.autonomy-policies.review-check-interval-ms:60000}",
            initialDelayString = "${service-management.autonomy-policies.review-check-interval-ms:60000}")
    public void checkOverdueReviews() {
        try {
            var handled = service.processOverdueReviews();
            if (handled > 0) {
                LOG.info("Handled {} overdue review(s) of automatic approvals", handled);
            }
        } catch (RuntimeException e) {
            LOG.error("Check of overdue reviews failed", e);
        }
    }
}
