package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Fallback if no change request feature provides the history: no change was ever approved automatically.
 */
@Configuration
public class ChangeRequestHistoryConfig {

    @Bean
    @ConditionalOnMissingBean(ChangeRequestHistory.class)
    public ChangeRequestHistory emptyChangeRequestHistory() {
        return new ChangeRequestHistory() {
            @Override
            public long countAutoApprovedSince(UUID policyId, Collection<UUID> targetIds, Instant since) {
                return 0;
            }

            @Override
            public boolean hasUnreviewedAutoApproval(Collection<UUID> targetIds) {
                return false;
            }

            @Override
            public List<OverdueReview> findOverdueReviews(Instant now) {
                return List.of();
            }
        };
    }
}
