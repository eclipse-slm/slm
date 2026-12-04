package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.config.LogRetentionProperties;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobEventRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class JobLogRetentionTest {

    private static final Instant NOW = Instant.parse("2026-06-01T03:45:00Z");

    AnsibleJobRepository jobs = mock(AnsibleJobRepository.class);
    JobLogChunkRepository logs = mock(JobLogChunkRepository.class);
    JobEventRepository events = mock(JobEventRepository.class);

    private JobLogRetention retention(Duration maxAge) {
        return new JobLogRetention(jobs, logs, events,
                new LogRetentionProperties(maxAge, LogRetentionProperties.DEFAULT_CLEANUP_CRON, 2, 3),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void disabledRetentionDoesNothing() {
        assertThat(retention(Duration.ZERO).purgeExpiredLogs()).isZero();
        assertThat(retention(null).purgeExpiredLogs()).isZero();
        assertThat(retention(Duration.ofDays(-1)).purgeExpiredLogs()).isZero();
        verifyNoInteractions(jobs, logs, events);
    }

    @Test
    void onlyFinalJobsFinishedBeforeMaxAgeAreSelected() {
        when(jobs.findJobIdsWithExpiredLogs(anyCollection(), any(), any())).thenReturn(List.of());

        retention(Duration.ofDays(90)).purgeExpiredLogs();

        verify(jobs).findJobIdsWithExpiredLogs(
                eq(List.of(AnsibleJobStatus.SUCCESSFUL, AnsibleJobStatus.FAILED, AnsibleJobStatus.CANCELED,
                        AnsibleJobStatus.TIMED_OUT)),
                eq(NOW.minus(Duration.ofDays(90))), eq(Pageable.ofSize(2)));
        verify(jobs, never()).markLogsPurged(any(), any(), any());
    }

    @Test
    void logsAreRemovedInBatchesAndJobsMarked() {
        var batch1 = List.of(UUID.randomUUID(), UUID.randomUUID());
        var batch2 = List.of(UUID.randomUUID());
        when(jobs.findJobIdsWithExpiredLogs(anyCollection(), any(), any()))
                .thenReturn(batch1).thenReturn(batch2).thenReturn(List.of());
        when(logs.findIdsByJobIdIn(eq(batch1), any()))
                .thenReturn(List.of(1L, 2L, 3L)).thenReturn(List.of(4L)).thenReturn(List.of());
        when(logs.findIdsByJobIdIn(eq(batch2), any())).thenReturn(List.of());
        when(logs.deleteByIdIn(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());
        when(events.findIdsWithStdoutByJobIdIn(eq(batch1), any())).thenReturn(List.of(7L)).thenReturn(List.of());
        when(events.findIdsWithStdoutByJobIdIn(eq(batch2), any())).thenReturn(List.of(8L)).thenReturn(List.of());
        when(jobs.markLogsPurged(any(), any(), any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());

        var purged = retention(Duration.ofDays(30)).purgeExpiredLogs();

        assertThat(purged).isEqualTo(3);
        verify(logs).deleteByIdIn(List.of(1L, 2L, 3L));
        verify(logs).deleteByIdIn(List.of(4L));
        verify(events).clearStdoutByIdIn(List.of(7L));
        verify(events).clearStdoutByIdIn(List.of(8L));
        verify(jobs).markLogsPurged(batch1, NOW, 30L);
        verify(jobs).markLogsPurged(batch2, NOW, 30L);
        verify(logs, atLeastOnce()).findIdsByJobIdIn(any(), eq(Pageable.ofSize(3)));
    }

    @Test
    void scheduledCleanupSwallowsFailures() {
        when(jobs.findJobIdsWithExpiredLogs(anyCollection(), any(), any())).thenThrow(new IllegalStateException("db"));

        retention(Duration.ofDays(1)).scheduledCleanup();

        assertThatThrownBy(() -> retention(Duration.ofDays(1)).purgeExpiredLogs()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidBatchSizesAreRejected() {
        assertThatThrownBy(() -> new LogRetentionProperties(Duration.ofDays(1), "-", 0, 1))
                .hasMessageContaining("job-batch-size");
        assertThatThrownBy(() -> new LogRetentionProperties(Duration.ofDays(1), "-", 1, 0))
                .hasMessageContaining("row-batch-size");
    }
}
