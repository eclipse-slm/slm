package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LogRetentionPropertiesTest {

    private static LogRetentionProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("ansible-service.jobs.log-retention", LogRetentionProperties.class);
    }

    @Test
    void defaultsToNinetyDaysNightly() {
        var properties = bind(Map.of());

        assertThat(properties.maxAgeDuration()).isEqualTo(Duration.ofDays(90));
        assertThat(properties.cleanupCron()).isEqualTo(LogRetentionProperties.DEFAULT_CLEANUP_CRON);
        assertThat(properties.enabled()).isTrue();
        assertThat(properties.jobBatchSize()).isEqualTo(100);
        assertThat(properties.rowBatchSize()).isEqualTo(1000);
    }

    @Test
    void plainNumbersAreDaysAndOtherFormatsAreAccepted() {
        assertThat(bind(Map.of("ansible-service.jobs.log-retention.max-age", "30")).maxAgeDuration()).isEqualTo(Duration.ofDays(30));
        assertThat(bind(Map.of("ansible-service.jobs.log-retention.max-age", "12h")).maxAgeDuration()).isEqualTo(Duration.ofHours(12));
        assertThat(bind(Map.of("ansible-service.jobs.log-retention.max-age", "P7D")).maxAgeDuration()).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void zeroOrEmptyDisablesTheRetention() {
        assertThat(bind(Map.of("ansible-service.jobs.log-retention.max-age", "0")).enabled()).isFalse();
        assertThat(bind(Map.of("ansible-service.jobs.log-retention.max-age", "")).enabled()).isFalse();
    }

    @Test
    void invalidMaxAgeFailsFast() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new LogRetentionProperties("ninety", "-", 1, 1))
                .hasMessageContaining("max-age");
    }
}
