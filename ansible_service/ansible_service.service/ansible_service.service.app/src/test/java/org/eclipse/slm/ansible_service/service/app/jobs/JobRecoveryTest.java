package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.JobHandle;
import org.eclipse.slm.ansible_service.service.app.launcher.JobListener;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JobRecoveryTest {

    private AnsibleJobRepository jobs;
    private JobEventRepository events;
    private OutboxEntryRepository outbox;
    private JobContainerLauncher launcher;
    private JobRunner runner;
    private LogStreamHub hub;
    private JobRunnerTest.RecordingTransactions tx;

    @BeforeEach
    void setUp() {
        jobs = mock(AnsibleJobRepository.class);
        events = mock(JobEventRepository.class);
        outbox = mock(OutboxEntryRepository.class);
        launcher = mock(JobContainerLauncher.class);
        runner = mock(JobRunner.class);
        hub = mock(LogStreamHub.class);
        tx = new JobRunnerTest.RecordingTransactions();
    }

    private JobRecovery recovery() {
        return new JobRecovery(jobs, events, outbox, launcher, runner, hub, new SyncTaskExecutor(), tx);
    }

    private AnsibleJobEntity job(AnsibleJobStatus status) {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer("https://keycloak/realms/fabos");
        job.setOwner("alice");
        job.setStatus(status);
        job.setRepo("r");
        job.setRef("main");
        job.setPlaybook("p.yml");
        job.setImage("ee");
        job.setCreatedAt(Instant.now());
        return job;
    }

    @Test
    void pendingAndPreparingJobsFailRunningJobsAreResumed() {
        var pending = job(AnsibleJobStatus.PENDING);
        var preparing = job(AnsibleJobStatus.PREPARING);
        var runningAlive = job(AnsibleJobStatus.RUNNING);
        var runningGone = job(AnsibleJobStatus.RUNNING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(pending, preparing, runningAlive, runningGone));
        when(events.findMaxCounter(any())).thenReturn(5);
        var handle = mock(JobHandle.class);
        var resumeListener = mock(JobListener.class);
        when(runner.resumeListener(runningAlive)).thenReturn(resumeListener);
        when(launcher.reattach(eq(runningAlive.getId()), eq(5), any())).thenReturn(Optional.of(handle));
        when(launcher.reattach(eq(runningGone.getId()), anyInt(), any())).thenReturn(Optional.empty());

        recovery().recover();

        assertThat(pending.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(pending.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SERVICE_RESTARTED);
        assertThat(pending.getFinishedAt()).isNotNull();
        assertThat(preparing.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(runningGone.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(runningGone.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SERVICE_RESTARTED);
        assertThat(runningAlive.getStatus()).isEqualTo(AnsibleJobStatus.RUNNING);
        verify(launcher).reattach(runningAlive.getId(), 5, resumeListener);
        verify(runner).resume(runningAlive, handle);
        verify(outbox, times(3)).save(any());
        verify(hub).complete(pending.getId(), "FAILED");
        verify(hub, never()).complete(eq(runningAlive.getId()), any());
    }

    @Test
    void failureOfOneJobDoesNotStopOthersAndIsRetriedLater() {
        var flaky = job(AnsibleJobStatus.RUNNING);
        var alive = job(AnsibleJobStatus.RUNNING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(flaky, alive));
        var flakyHandle = mock(JobHandle.class);
        var aliveHandle = mock(JobHandle.class);
        when(launcher.reattach(eq(flaky.getId()), anyInt(), any()))
                .thenThrow(new IllegalStateException("docker unreachable"))
                .thenReturn(Optional.of(flakyHandle));
        when(launcher.reattach(eq(alive.getId()), anyInt(), any())).thenReturn(Optional.of(aliveHandle));
        var recovery = recovery();

        assertThatCode(recovery::recover).doesNotThrowAnyException();

        assertThat(flaky.getStatus()).isEqualTo(AnsibleJobStatus.RUNNING);
        verify(runner).resume(alive, aliveHandle);
        verify(runner, never()).resume(eq(flaky), any());
        verifyNoInteractions(outbox);

        // periodic retry: the flaky job is taken over, the already resumed one is not attached twice
        recovery.recover();

        verify(runner).resume(flaky, flakyHandle);
        verify(launcher, times(1)).reattach(eq(alive.getId()), anyInt(), any());
        verify(runner, times(1)).resume(eq(alive), any());

        // nothing left to recover: further runs do not touch the database
        recovery.recover();
        verify(jobs, times(2)).findByStatusIn(anyCollection());
    }

    @Test
    void failingDatabaseWriteIsRetried() {
        var pending = job(AnsibleJobStatus.PENDING);
        var other = job(AnsibleJobStatus.PREPARING);
        var pendingReloaded = job(AnsibleJobStatus.PENDING);
        pendingReloaded.setId(pending.getId());
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(pending, other), List.of(pendingReloaded));
        when(jobs.save(pending)).thenThrow(new IllegalStateException("db down"));
        var recovery = recovery();

        assertThatCode(recovery::recover).doesNotThrowAnyException();
        verify(jobs).save(other);
        verify(outbox, times(1)).save(any());

        recovery.recover();
        verify(jobs).save(pendingReloaded);
        assertThat(pendingReloaded.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(pendingReloaded.getErrorMessage()).contains("pending");
        verify(outbox, times(2)).save(any());
    }

    @Test
    void orphanedContainerOfPreparingJobIsCanceledAndAwaited() {
        var preparing = job(AnsibleJobStatus.PREPARING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(preparing));
        var handle = mock(JobHandle.class);
        when(launcher.reattach(eq(preparing.getId()), eq(Integer.MAX_VALUE), any())).thenReturn(Optional.of(handle));

        recovery().recover();

        var order = inOrder(handle);
        order.verify(handle).cancel();
        order.verify(handle).await();
        verify(runner, never()).resume(any(), any());
        assertThat(preparing.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(preparing.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SERVICE_RESTARTED);
    }

    @Test
    void failingOrphanCleanupIsOnlyLogged() {
        var pending = job(AnsibleJobStatus.PENDING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(pending));
        when(launcher.reattach(any(), anyInt(), any())).thenThrow(new IllegalStateException("docker unreachable"));

        assertThatCode(recovery()::recover).doesNotThrowAnyException();

        assertThat(pending.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        verify(outbox).save(any());
    }

    @Test
    void jobsCreatedAfterStartAreNotTouched() {
        var recovery = recovery();
        var fresh = job(AnsibleJobStatus.PENDING);
        fresh.setCreatedAt(Instant.now().plus(Duration.ofSeconds(5)));
        var freshRunning = job(AnsibleJobStatus.RUNNING);
        freshRunning.setCreatedAt(Instant.now().plus(Duration.ofSeconds(5)));
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(fresh, freshRunning));

        recovery.recover();

        assertThat(fresh.getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
        verifyNoInteractions(launcher, outbox, runner, hub);
    }

    @Test
    void failedJobAndItsEventAreStoredInOneTransaction() {
        var pending = job(AnsibleJobStatus.PENDING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(pending));
        var inTransaction = new java.util.ArrayList<Boolean>();
        when(jobs.save(any())).thenAnswer(inv -> { inTransaction.add(tx.active); return inv.getArgument(0); });
        when(outbox.save(any())).thenAnswer(inv -> { inTransaction.add(tx.active); return inv.getArgument(0); });
        when(launcher.reattach(any(), anyInt(), any())).thenReturn(Optional.empty());

        recovery().recover();

        assertThat(inTransaction).containsExactly(true, true);
        assertThat(tx.count).isEqualTo(1);
    }

    @Test
    void rejectedResumeCancelsAndAwaitsHandleAndIsRetried() {
        var running = job(AnsibleJobStatus.RUNNING);
        when(jobs.findByStatusIn(anyCollection())).thenReturn(List.of(running));
        var handle = mock(JobHandle.class);
        when(launcher.reattach(eq(running.getId()), anyInt(), any())).thenReturn(Optional.of(handle));
        var recovery = new JobRecovery(jobs, events, outbox, launcher, runner, hub,
                task -> { throw new org.springframework.core.task.TaskRejectedException("full"); }, tx);

        assertThatCode(recovery::recover).doesNotThrowAnyException();

        var order = inOrder(handle);
        order.verify(handle).cancel();
        order.verify(handle).await();
        assertThat(running.getStatus()).isEqualTo(AnsibleJobStatus.RUNNING);
        verifyNoInteractions(outbox);
    }
}
