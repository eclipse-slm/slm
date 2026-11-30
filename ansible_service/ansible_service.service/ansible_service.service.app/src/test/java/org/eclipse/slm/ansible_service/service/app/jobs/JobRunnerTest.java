package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.SecretOutputs;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.launcher.*;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.workspace.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class JobRunnerTest {

    static final String ISSUER = "https://kc/realms/slm";

    AnsibleJobRepository jobs = mock(AnsibleJobRepository.class);
    JobEventRepository events = mock(JobEventRepository.class);
    JobLogChunkRepository logs = mock(JobLogChunkRepository.class);
    OutboxEntryRepository outbox = mock(OutboxEntryRepository.class);
    RepoFetcher repoFetcher = mock(RepoFetcher.class);
    JobContainerLauncher launcher = mock(JobContainerLauncher.class);
    LogStreamHub hub = mock(LogStreamHub.class);
    VaultSecretReader vault = mock(VaultSecretReader.class);
    Map<UUID, AnsibleJobEntity> store = new HashMap<>();

    AnsibleServiceProperties props = new AnsibleServiceProperties(
            new AnsibleServiceProperties.Jobs(2, 20, "default-ee:1", List.of("default-ee", "ghcr.io/eclipse-slm/"),
                    1.0, 1024, 1000, 0, "/tmp/cache"),
            new AnsibleServiceProperties.Docker("unix:///var/run/docker.sock", "slm-jobs"),
            new AnsibleServiceProperties.Security(
                    List.of(new AnsibleServiceProperties.ClientRef(ISSUER, "resource-management")), List.of(),
                    "slm-admin", "ansible-service", List.of()));

    PreparedContexts prepared = new PreparedContexts();
    JobRunner runner;
    RecordingTransactions tx = new RecordingTransactions();
    /** Statuses of the outbox entries stored successfully, in order. */
    List<String> outboxStatuses = new ArrayList<>();
    /** For each job/outbox save: whether it happened inside a transaction callback. */
    List<Boolean> savedInTransaction = new ArrayList<>();

    /** Runs callbacks directly and records whether a callback is active. */
    static class RecordingTransactions implements TransactionOperations {
        boolean active;
        int count;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            active = true;
            count++;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                active = false;
            }
        }
    }

    private static String status(OutboxEntryEntity entry) {
        try {
            return new ObjectMapper().readTree(entry.getPayload()).get("status").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        when(jobs.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))));
        when(jobs.save(any())).thenAnswer(inv -> {
            savedInTransaction.add(tx.active);
            AnsibleJobEntity e = inv.getArgument(0);
            store.put(e.getId(), e);
            return e;
        });
        when(outbox.save(any())).thenAnswer(inv -> {
            savedInTransaction.add(tx.active);
            OutboxEntryEntity e = inv.getArgument(0);
            outboxStatuses.add(status(e));
            return e;
        });
        when(events.findByJobIdOrderByCounterAsc(any())).thenReturn(List.of());
        when(repoFetcher.fetch(any(), any(), any(), any())).thenReturn(
                new RepoFetcher.FetchedRepo("c0ffee", Map.of("install.yml", "- hosts: all\n".getBytes())));
        runner = new JobRunner(jobs, events, logs, outbox, repoFetcher, launcher, hub, props, prepared,
                new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder()), tx);
        runner.setRetryBackoff(Duration.ZERO);
    }

    /** Prepares the job's context like {@link JobService#create} does and runs the job. */
    private void run(UUID jobId, AnsibleJobCreateRequest request) {
        prepare(jobId, request);
        runner.run(jobId, request);
    }

    private void prepare(UUID jobId, AnsibleJobCreateRequest request) {
        prepared.put(jobId, new JobContextResolver().resolve(request,
                req -> { throw new AssertionError("no lookup"); }, vault, false));
    }

    private AnsibleJobEntity pendingJob(AnsibleActionDTO action) {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(ISSUER);
        job.setOwner("alice");
        job.setStatus(AnsibleJobStatus.PENDING);
        job.setRepo(action.repo());
        job.setRef(action.ref());
        job.setPlaybook(action.playbook());
        job.setImage(action.image() == null ? "default-ee:1" : action.image());
        job.setCreatedAt(Instant.now());
        store.put(job.getId(), job);
        return job;
    }

    private AnsibleActionDTO action(String image, boolean tokenAccess) {
        return new AnsibleActionDTO("https://git/r.git", "main", "install.yml", image, Set.of(), List.of(), null,
                tokenAccess, null, null);
    }

    private static AnsibleJobCreateRequest request(AnsibleActionDTO action, Map<String, String> secretVars) {
        return new AnsibleJobCreateRequest(action, null, null, Map.of(), secretVars, null);
    }

    /** Fake handle that delivers the given events synchronously in await(), honouring the listener contract. */
    private JobHandle handle(JobHandle.Result result, List<RunnerEvent> emit, JobListener[] listenerRef) {
        return new JobHandle() {
            public String containerId() { return "cid"; }
            public Result await() {
                emit.forEach(e -> { listenerRef[0].onLogLine(e.stdout()); listenerRef[0].onEvent(e); });
                return result;
            }
            public void cancel() { }
        };
    }

    private JobListener[] startReturns(JobHandle.Result result, List<RunnerEvent> emit) {
        var listenerRef = new JobListener[1];
        when(launcher.start(any(), any(), any(), any())).thenAnswer(inv -> {
            listenerRef[0] = inv.getArgument(3);
            return handle(result, emit, listenerRef);
        });
        return listenerRef;
    }

    private static RunnerEvent event(int counter, String name, String host, String task, boolean failed, String stdout) {
        return new RunnerEvent(counter, name, host, task, failed, stdout, Instant.now(), null, null);
    }

    @Test
    void successfulRunStoresArtifactDataAndWritesOutbox() {
        var action = action(null, false);
        var job = pendingJob(action);
        var stats = new RunnerEvent(9, "playbook_on_stats", null, null, false, "PLAY RECAP", Instant.now(),
                Map.of("vm_ip", "10.0.0.42"), Map.of("h1", new HostRecap(1, 0, 0, 0, 0, 0, 0)));
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(stats));

        run(job.getId(), request(action, Map.of()));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorMessage()).isNull();
        assertThat(done.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(JobMapper.toDto(done).recap()).containsEntry("h1", new HostRecap(1, 0, 0, 0, 0, 0, 0));
        assertThat(done.getCommitId()).isEqualTo("c0ffee");
        assertThat(done.getContainerId()).isEqualTo("cid");
        assertThat(done.getStartedAt()).isNotNull();
        assertThat(done.getFinishedAt()).isNotNull();
        assertThat(outboxStatuses).containsExactly("PREPARING", "RUNNING", "SUCCESSFUL");
        assertThat(savedInTransaction).hasSize(6).containsOnly(true);
        assertThat(tx.count).isEqualTo(3);
        verify(events).save(any());
        verify(hub).complete(job.getId(), "SUCCESSFUL");
    }

    @Test
    void nonZeroExitCodeFailsWithPlaybookFailed() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2),
                List.of(event(3, "runner_on_failed", "h1", "boom", true, "fatal: [h1]")));

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        assertThat(done.getErrorMessage()).contains("boom").contains("h1");
    }

    @Test
    void timeoutAndCancelMapToStatus() {
        var action = action(null, false);
        var job1 = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.TIMED_OUT, -1), List.of());
        run(job1.getId(), new AnsibleJobCreateRequest(action, null, null, null, null, null));
        assertThat(store.get(job1.getId()).getStatus()).isEqualTo(AnsibleJobStatus.TIMED_OUT);

        var job2 = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.CANCELED, -1), List.of());
        run(job2.getId(), new AnsibleJobCreateRequest(action, null, null, null, null, null));
        assertThat(store.get(job2.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"evil.io/ee:1", "default-ee.evil.io/x:1", "default-eevil/x"})
    void disallowedImageFailsBeforeStart(String image) {
        var action = action(image, false);
        var job = pendingJob(action);

        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.IMAGE_NOT_ALLOWED);
        verify(launcher, never()).start(any(), any(), any(), any());
    }

    @Test
    void tokenAccessIsRejectedInThisVersion() {
        var action = action(null, true);
        var job = pendingJob(action);

        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED);
    }

    @Test
    void repoFailureFailsWithRepoCloneFailed() {
        var action = action(null, false);
        var job = pendingJob(action);
        when(repoFetcher.fetch(any(), any(), any(), any())).thenThrow(new RepoFetcher.RepoFetchException("nope pw-12345", null));

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        var done = store.get(job.getId());
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.REPO_CLONE_FAILED);
        assertThat(done.getErrorMessage()).isEqualTo("nope ********");
    }

    @Test
    void secretsAreMaskedInLogs() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0),
                List.of(event(1, "runner_on_ok", "h", "t", false, "value=pw-12345")));

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        verify(hub).publish(job.getId(), "value=********");
    }

    // --- addendum 1: task and host are masked
    @Test
    void taskAndHostOfEventsAreMasked() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2),
                List.of(event(1, "runner_on_failed", "host-pw-12345", "set pw-12345", true, "x")));

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        var captor = ArgumentCaptor.forClass(JobEventEntity.class);
        verify(events).save(captor.capture());
        assertThat(captor.getValue().getTask()).isEqualTo("set ********");
        assertThat(captor.getValue().getHost()).isEqualTo("host-********");
        assertThat(store.get(job.getId()).getErrorMessage()).doesNotContain("pw-12345").contains("set ********");
    }

    // --- addendum 2 / 15: image pull failures do not take over the Docker message
    @Test
    void imagePullFailureDoesNotExposeDockerMessage() {
        var action = action(null, false);
        var job = pendingJob(action);
        doThrow(new RuntimeException("registry auth pw-12345 failed")).when(launcher).ensureImage(anyString());

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        var done = store.get(job.getId());
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.IMAGE_PULL_FAILED);
        assertThat(done.getErrorMessage()).isEqualTo("Image pull failed (RuntimeException)");
        verify(launcher, never()).start(any(), any(), any(), any());
    }

    // --- addendum 3: CRLF normalisation
    @Test
    void crlfIsNormalisedInLogLinesAndEventStdout() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0),
                List.of(event(1, "runner_on_ok", "h", "t", false, "a\r\nb\rc pw-12345")));

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        verify(hub).publish(job.getId(), "a\nb\nc ********");
        var chunk = ArgumentCaptor.forClass(JobLogChunkEntity.class);
        verify(logs).save(chunk.capture());
        assertThat(chunk.getValue().getContent()).isEqualTo("a\nb\nc ********\n");
        var saved = ArgumentCaptor.forClass(JobEventEntity.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getStdout()).isEqualTo("a\nb\nc ********");
    }

    // --- addendum 4: resume only monitors the job
    @Test
    void resumeSetsFinalStatusWithoutArtifactData() {
        var job = pendingJob(action(null, false));
        job.setStatus(AnsibleJobStatus.RUNNING);
        var stats = new RunnerEvent(9, "playbook_on_stats", null, null, false, "PLAY RECAP", Instant.now(),
                Map.of("vm_ip", "10.0.0.42"), Map.of());
        var listenerRef = new JobListener[]{runner.resumeListener(job)};

        runner.resume(job, handle(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(stats), listenerRef));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getArtifactData()).isNull();
        assertThat(done.getFinishedAt()).isNotNull();
        verifyNoInteractions(logs, events);
        verify(hub, never()).publish(any(), any());
        verify(hub).complete(job.getId(), "SUCCESSFUL");
        verify(outbox).save(any());
    }

    @Test
    void resumeWithNonZeroExitCodeReportsUnavailableLogs() {
        var job = pendingJob(action(null, false));
        job.setStatus(AnsibleJobStatus.RUNNING);

        runner.resume(job, handle(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2), List.of(), new JobListener[1]));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        assertThat(done.getErrorMessage())
                .isEqualTo("Job finished after service restart with exit code 2; logs are not available");
    }

    @Test
    void resumeListenerDiscardsOutput() {
        var job = pendingJob(action(null, false));
        var listener = runner.resumeListener(job);

        listener.onLogLine("x");
        listener.onEvent(event(1, "runner_on_failed", "h", "t", true, "secret"));

        verifyNoInteractions(logs, events, hub);
    }

    @Test
    void resumeCanBeCanceled() {
        var job = pendingJob(action(null, false));
        job.setStatus(AnsibleJobStatus.RUNNING);
        var canceled = new boolean[1];
        var handle = new JobHandle() {
            public String containerId() { return "cid"; }
            public Result await() {
                assertThat(runner.cancel(job.getId())).isTrue();
                return new Result(canceled[0] ? Outcome.CANCELED : Outcome.COMPLETED, -1);
            }
            public void cancel() { canceled[0] = true; }
        };

        runner.resume(job, handle);

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
        assertThat(runner.cancel(job.getId())).isFalse();
    }

    // --- addendum 11: incomplete log stream on success
    @Test
    void successWithIncompleteLogStreamStaysSuccessfulWithMessage() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0, false), List.of());

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorCode()).isNull();
        assertThat(done.getErrorMessage()).isEqualTo("Log stream incomplete; artifact data may be missing");
    }

    // --- addendum 12: vanished container
    @Test
    void vanishedContainerFailsWithExitCodeMessage() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, -1, false), List.of());

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        assertThat(done.getErrorMessage()).isEqualTo("ansible-runner exited with code -1");
    }

    // --- addendum 14: no exception messages of unexpected errors
    @Test
    void unexpectedErrorDoesNotExposeExceptionMessage() {
        var action = action(null, false);
        var job = pendingJob(action);
        when(launcher.start(any(), any(), any(), any())).thenThrow(new RuntimeException("Bearer secret-token"));

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(done.getErrorMessage()).isEqualTo("Unexpected error (RuntimeException)").doesNotContain("secret-token");
    }

    @Test
    void failureAfterStartStillAwaitsHandle() {
        var action = action(null, false);
        var job = pendingJob(action);
        var awaited = new boolean[2];
        when(launcher.start(any(), any(), any(), any())).thenReturn(new JobHandle() {
            public String containerId() { throw new IllegalStateException("broken"); }
            public Result await() { awaited[0] = true; return new Result(Outcome.CANCELED, -1); }
            public void cancel() { awaited[1] = true; }
        });

        run(job.getId(), request(action, null));

        assertThat(awaited).containsExactly(true, true);
        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
    }

    // --- hardening: final status is never reclassified and always reaches SSE subscribers

    @Test
    void failingOutboxSaveOfFinalStatusIsRetriedAndStaysSuccessful() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of());
        var failures = new int[1];
        doAnswer(inv -> {
            OutboxEntryEntity e = inv.getArgument(0);
            if (status(e).equals("SUCCESSFUL") && failures[0]++ == 0) {
                throw new IllegalStateException("deadlock");
            }
            outboxStatuses.add(status(e));
            return e;
        }).when(outbox).save(any());

        run(job.getId(), request(action, null));

        assertThat(outboxStatuses).containsExactly("PREPARING", "RUNNING", "SUCCESSFUL");
        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorCode()).isNull();
        verify(hub).complete(job.getId(), "SUCCESSFUL");
    }

    @Test
    void finalStatusThatCannotBeStoredIsStillSentToSubscribersAndNothingEscapes() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of());
        doAnswer(inv -> {
            AnsibleJobEntity e = inv.getArgument(0);
            if (e.getStatus().isFinal()) {
                throw new IllegalStateException("db down");
            }
            return e;
        }).when(jobs).save(any());

        assertThatCode(() -> run(job.getId(), request(action, null))).doesNotThrowAnyException();

        // PREPARING, RUNNING and the attempts to store SUCCESSFUL (the entity is the same object in every call)
        verify(jobs, times(2 + JobRunner.FINAL_SAVE_ATTEMPTS)).save(any());
        assertThat(outboxStatuses).containsExactly("PREPARING", "RUNNING");
        verify(hub).complete(job.getId(), "SUCCESSFUL");
        verify(hub, never()).complete(job.getId(), "FAILED");
    }

    @Test
    void failingLookupOfJobDoesNotEscape() {
        when(jobs.findById(any())).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> run(UUID.randomUUID(), request(action(null, false), null)))
                .doesNotThrowAnyException();
        verifyNoInteractions(launcher, hub);
        assertThat(prepared.size()).isZero();
    }

    @Test
    void errorDuringPreparationFailsJobWithInternalError() {
        var action = action(null, false);
        var job = pendingJob(action);
        when(repoFetcher.fetch(any(), any(), any(), any())).thenThrow(new NoClassDefFoundError("x"));

        assertThatCode(() -> run(job.getId(), request(action, null))).doesNotThrowAnyException();

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(done.getErrorMessage()).isEqualTo("Unexpected error (NoClassDefFoundError)");
        verify(hub).complete(job.getId(), "FAILED");
    }

    @Test
    void jobsQueuedAtShutdownAreNotStarted() {
        var action = action(null, false);
        var job = pendingJob(action);

        runner.onShutdown();
        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
        verifyNoInteractions(outbox, launcher, hub);
        assertThat(prepared.size()).isZero();
    }

    // --- hardening: cancel of PENDING / PREPARING jobs

    @Test
    void cancelOfUnknownJobReturnsFalse() {
        assertThat(runner.cancel(UUID.randomUUID())).isFalse();
    }

    @Test
    void registeredJobCanceledBeforeRunIsCanceledWithoutPreparation() {
        var action = action(null, false);
        var job = pendingJob(action);
        prepare(job.getId(), request(action, null));
        runner.register(job.getId());

        assertThat(runner.cancel(job.getId())).isTrue();
        // the context of a waiting job is dropped right away, not only when its turn comes
        assertThat(prepared.size()).isZero();
        runner.run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
        assertThat(done.getFinishedAt()).isNotNull();
        assertThat(outboxStatuses).containsExactly("CANCELED");
        verifyNoInteractions(repoFetcher, launcher);
        verify(hub).complete(job.getId(), "CANCELED");
        assertThat(runner.cancel(job.getId())).isFalse();
    }

    @Test
    void unregisteredJobCannotBeCanceled() {
        var id = UUID.randomUUID();
        runner.register(id);
        runner.unregister(id);

        assertThat(runner.cancel(id)).isFalse();
    }

    @Test
    void cancelDuringPreparationPreventsStart() {
        var action = action(null, false);
        var job = pendingJob(action);
        runner.register(job.getId());
        when(repoFetcher.fetch(any(), any(), any(), any())).thenAnswer(inv -> {
            assertThat(runner.cancel(job.getId())).isTrue();
            return new RepoFetcher.FetchedRepo("c0ffee", Map.of("install.yml", "- hosts: all\n".getBytes()));
        });

        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
        assertThat(outboxStatuses).containsExactly("PREPARING", "CANCELED");
        verify(launcher, never()).start(any(), any(), any(), any());
        verify(hub).complete(job.getId(), "CANCELED");
    }

    @Test
    void cancelWhileStartingStopsTheStartedContainer() {
        var action = action(null, false);
        var job = pendingJob(action);
        runner.register(job.getId());
        var canceled = new boolean[1];
        when(launcher.start(any(), any(), any(), any())).thenAnswer(inv -> {
            // the handle is not known to the runner yet
            assertThat(runner.cancel(job.getId())).isTrue();
            return new JobHandle() {
                public String containerId() { return "cid"; }
                public Result await() { return new Result(canceled[0] ? Outcome.CANCELED : Outcome.COMPLETED, 0); }
                public void cancel() { canceled[0] = true; }
            };
        });

        run(job.getId(), request(action, null));

        assertThat(canceled[0]).isTrue();
        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
    }

    @Test
    void cancelOfRunningJobCancelsHandle() {
        var action = action(null, false);
        var job = pendingJob(action);
        runner.register(job.getId());
        var canceled = new boolean[1];
        when(launcher.start(any(), any(), any(), any())).thenReturn(new JobHandle() {
            public String containerId() { return "cid"; }
            public Result await() {
                assertThat(runner.cancel(job.getId())).isTrue();
                return new Result(canceled[0] ? Outcome.CANCELED : Outcome.COMPLETED, 0);
            }
            public void cancel() { canceled[0] = true; }
        });

        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
    }

    // --- hardening: listener persistence failures do not lose artifact data

    @Test
    void failingEventInsertDoesNotLoseArtifactData() {
        var action = action(null, false);
        var job = pendingJob(action);
        var stats = new RunnerEvent(9, "playbook_on_stats", null, null, false, "PLAY RECAP", Instant.now(),
                Map.of("vm_ip", "10.0.0.42"), Map.of("h1", new HostRecap(1, 0, 0, 0, 0, 0, 0)));
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(stats));
        when(events.save(any())).thenThrow(new IllegalStateException("duplicate"));
        when(logs.save(any())).thenThrow(new IllegalStateException("db down"));

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(done.getRecap()).containsKey("h1");
        verify(hub).publish(job.getId(), "PLAY RECAP");
    }

    // --- hardening: IllegalArgumentException classification

    @Test
    void ownValidationInsideRunFailsWithInvalidRequest() {
        var action = action(null, false);
        var job = pendingJob(action);

        run(job.getId(), new AnsibleJobCreateRequest(action, null, null, Map.of("ansible_host", "x"), null, null));

        var done = store.get(job.getId());
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
        assertThat(done.getErrorMessage()).contains("ansible_host");
        verify(launcher, never()).start(any(), any(), any(), any());
    }

    @Test
    void invalidContainerSpecFailsWithInvalidRequest() {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of(), List.of(), null,
                false, null, new ContainerResources(-1.0, null));
        var job = pendingJob(action);

        run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
        verify(launcher, never()).start(any(), any(), any(), any());
    }

    @Test
    void unexpectedIllegalArgumentExceptionIsInternalError() {
        var action = action(null, false);
        var job = pendingJob(action);
        when(launcher.start(any(), any(), any(), any())).thenThrow(new IllegalArgumentException("Bearer secret-token"));

        run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(done.getErrorMessage()).isEqualTo("Unexpected error (IllegalArgumentException)");
    }


    // --- prepared contexts (resolved by JobService.create)

    @Test
    void missingContextFailsWithInternalError() {
        var action = action(null, false);
        var job = pendingJob(action);

        runner.run(job.getId(), request(action, null));

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(done.getErrorMessage()).isEqualTo("Prepared context missing");
        assertThat(done.getFinishedAt()).isNotNull();
        assertThat(outboxStatuses).containsExactly("FAILED");
        verifyNoInteractions(repoFetcher, launcher, vault);
        verify(hub).complete(job.getId(), "FAILED");
    }

    @Test
    void runUsesThePreparedContextAndNeverResolvesItself() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        // the prepared context carries a secret the request does not have: it must be the one used for masking
        prepared.put(job.getId(), new org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext(
                null, null, null, null, null, null, null, Map.of("p", "ctx-secret-1"), null, "git-user", "git-pw-1"));
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0),
                List.of(event(1, "runner_on_ok", "h", "t", false, "value=ctx-secret-1")));

        runner.run(job.getId(), request);

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        verify(hub).publish(job.getId(), "value=********");
        verify(repoFetcher).fetch("https://git/r.git", "main", "git-user", "git-pw-1");
        verifyNoInteractions(vault);
    }

    @Test
    void contextIsNotHeldAfterTheRun() {
        var action = action(null, false);
        var ok = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of());
        run(ok.getId(), request(action, Map.of("p", "pw-12345")));
        assertThat(store.get(ok.getId()).getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(prepared.size()).isZero();

        var failing = pendingJob(action);
        when(repoFetcher.fetch(any(), any(), any(), any())).thenThrow(new RepoFetcher.RepoFetchException("nope", null));
        run(failing.getId(), request(action, Map.of("p", "pw-12345")));
        assertThat(store.get(failing.getId()).getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(prepared.size()).isZero();
    }

    @Test
    void contextOfJobFailingBeforeItsContextIsUsedIsDropped() {
        var action = action(null, true);
        var job = pendingJob(action);

        run(job.getId(), request(action, Map.of("p", "pw-12345")));

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED);
        assertThat(prepared.size()).isZero();
    }

    @Test
    void contextOfUnknownJobIsDropped() {
        var id = UUID.randomUUID();

        run(id, request(action(null, false), null));

        assertThat(prepared.size()).isZero();
        verifyNoInteractions(launcher, hub);
    }

    @Test
    void cancelOfPendingJobDiscardsItsContext() {
        var action = action(null, false);
        var job = pendingJob(action);
        prepare(job.getId(), request(action, null));
        runner.register(job.getId());

        assertThat(runner.cancel(job.getId())).isTrue();

        assertThat(prepared.take(job.getId())).isEmpty();
    }

    @Test
    void cancelOfUnknownJobKeepsContextsOfOtherJobs() {
        var action = action(null, false);
        var job = pendingJob(action);
        prepare(job.getId(), request(action, null));
        runner.register(job.getId());

        assertThat(runner.cancel(UUID.randomUUID())).isFalse();

        assertThat(prepared.size()).isEqualTo(1);
    }

    @Test
    void cancelOfNotRegisteredJobDoesNotDiscardItsContext() {
        // the job may still be on its way to the runner; only cancels that succeed drop the context
        var action = action(null, false);
        var job = pendingJob(action);
        prepare(job.getId(), request(action, null));

        assertThat(runner.cancel(job.getId())).isFalse();

        assertThat(prepared.size()).isEqualTo(1);
    }

    @Test
    void canceledJobWhoseContextIsGoneIsCanceledNotFailed() {
        // cancel() set its flag and dropped the context: run() must report CANCELED, not "Prepared context missing"
        var action = action(null, false);
        var job = pendingJob(action);
        runner.register(job.getId());
        assertThat(runner.cancel(job.getId())).isTrue();

        runner.run(job.getId(), request(action, null));

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
        assertThat(store.get(job.getId()).getErrorCode()).isNull();
    }

    @Test
    void cancelDuringPreparationDoesNotAffectTheContextInUse() {
        var action = action(null, false);
        var job = pendingJob(action);
        prepare(job.getId(), request(action, Map.of("p", "pw-12345")));
        runner.register(job.getId());
        when(repoFetcher.fetch(any(), any(), any(), any())).thenAnswer(inv -> {
            assertThat(prepared.size()).isZero(); // already taken by the runner
            assertThat(runner.cancel(job.getId())).isTrue();
            return new RepoFetcher.FetchedRepo("c0ffee", Map.of("install.yml", "- hosts: all\n".getBytes()));
        });

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")));

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
        assertThat(prepared.size()).isZero();
    }

    // ------------------------------------------------------------ secret output channel

    static final String OUT_SECRET = "kube-secret-value-9876";

    private static RunnerEvent statsWith(Map<String, Object> artifactData) {
        return new RunnerEvent(9, "playbook_on_stats", null, null, false, "PLAY RECAP", Instant.now(), artifactData,
                Map.of("h1", new HostRecap(1, 0, 0, 0, 0, 0, 0)));
    }

    private SecretOutputs.Writer prepareWithOutput(UUID jobId, AnsibleJobCreateRequest request) {
        prepare(jobId, request);
        var outputs = new SecretOutputs(List.of("resources"));
        var writer = outputs.writer(outputs.parse("resources/c1"), vault);
        prepared.putOutputWriter(jobId, writer);
        return writer;
    }

    private String allStoredText(UUID jobId) {
        var text = new StringBuilder();
        var logCaptor = ArgumentCaptor.forClass(JobLogChunkEntity.class);
        verify(logs, atLeast(0)).save(logCaptor.capture());
        logCaptor.getAllValues().forEach(l -> text.append(l.getContent()));
        var eventCaptor = ArgumentCaptor.forClass(JobEventEntity.class);
        verify(events, atLeast(0)).save(eventCaptor.capture());
        eventCaptor.getAllValues().forEach(e -> text.append(e.getStdout()).append(e.getTask()).append(e.getHost()));
        var outboxCaptor = ArgumentCaptor.forClass(OutboxEntryEntity.class);
        verify(outbox, atLeast(0)).save(outboxCaptor.capture());
        outboxCaptor.getAllValues().forEach(o -> text.append(o.getPayload()));
        var job = store.get(jobId);
        text.append(job.getArtifactData()).append(job.getErrorMessage());
        text.append(JobMapper.toDto(job));
        return text.toString();
    }

    @Test
    void secretOutputsAreWrittenToVaultAndStrippedEverywhere() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepareWithOutput(job.getId(), request);
        var artifact = new LinkedHashMap<String, Object>();
        artifact.put("vm_ip", "10.0.0.42");
        artifact.put(JobRunner.SECRET_OUTPUTS_KEY, Map.of("kube_conf", OUT_SECRET));
        // the secret also shows up in a later output line: it is masked once known
        var later = event(10, "runner_on_ok", "h1", "debug", false, "value " + OUT_SECRET);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(statsWith(artifact), later));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorCode()).isNull();
        verify(vault).putKv("resources", "c1", Map.of("kube_conf", OUT_SECRET));
        assertThat(done.getArtifactData()).containsEntry("vm_ip", "10.0.0.42")
                .doesNotContainKey(JobRunner.SECRET_OUTPUTS_KEY);
        assertThat(JobMapper.toDto(done).artifactData()).doesNotContainKey(JobRunner.SECRET_OUTPUTS_KEY);
        assertThat(allStoredText(job.getId())).doesNotContain(OUT_SECRET).doesNotContain(JobRunner.SECRET_OUTPUTS_KEY);
        var published = ArgumentCaptor.forClass(String.class);
        verify(hub, atLeastOnce()).publish(eq(job.getId()), published.capture());
        assertThat(String.join("\n", published.getAllValues())).doesNotContain(OUT_SECRET);
        assertThat(prepared.takeOutputWriter(job.getId())).isEmpty();
    }

    @Test
    void secretOutputsWithoutSecretOutputPathFailTheJobAndAreStillStripped() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepare(job.getId(), request); // no writer
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(statsWith(
                Map.of("a", "b", JobRunner.SECRET_OUTPUTS_KEY, Map.of("kube_conf", OUT_SECRET)))));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_OUTPUT_NOT_CONFIGURED);
        assertThat(done.getArtifactData()).containsOnlyKeys("a");
        assertThat(allStoredText(job.getId())).doesNotContain(OUT_SECRET);
        verify(vault, never()).putKv(any(), any(), any());
    }

    @Test
    void vaultWriteFailureFailsTheJobWithoutSecretInMessage() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepareWithOutput(job.getId(), request);
        doThrow(new IllegalStateException("vault said " + OUT_SECRET + " Bearer hvs.tok")).when(vault)
                .putKv(any(), any(), any());
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(statsWith(
                Map.of(JobRunner.SECRET_OUTPUTS_KEY, Map.of("kube_conf", OUT_SECRET)))));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(done.getErrorMessage()).doesNotContain(OUT_SECRET).doesNotContain("hvs.tok");
        assertThat(done.getArtifactData()).isEmpty();
        assertThat(allStoredText(job.getId())).doesNotContain(OUT_SECRET).doesNotContain("hvs.tok");
    }

    @Test
    void failedPlaybookDoesNotWriteSecretOutputsButStripsAndMasksThem() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepareWithOutput(job.getId(), request);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2), List.of(
                statsWith(Map.of(JobRunner.SECRET_OUTPUTS_KEY, Map.of("kube_conf", OUT_SECRET))),
                event(10, "runner_on_failed", "h1", "t", true, "fatal " + OUT_SECRET)));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        verify(vault, never()).putKv(any(), any(), any());
        assertThat(allStoredText(job.getId())).doesNotContain(OUT_SECRET);
    }

    @Test
    void malformedSecretOutputsFailTheJobAndAreMaskedAndStripped() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepareWithOutput(job.getId(), request);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(
                statsWith(Map.of(JobRunner.SECRET_OUTPUTS_KEY, Map.of("a", OUT_SECRET, "b", 5))),
                event(10, "runner_on_ok", "h1", "t", false, "x " + OUT_SECRET)));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        verify(vault, never()).putKv(any(), any(), any());
        assertThat(allStoredText(job.getId())).doesNotContain(OUT_SECRET);
    }

    @Test
    void emptySecretOutputsAreNoOpEvenWithoutPath() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepare(job.getId(), request);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(statsWith(
                Map.of("a", "b", JobRunner.SECRET_OUTPUTS_KEY, Map.of()))));

        runner.run(job.getId(), request);

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getArtifactData()).containsOnlyKeys("a");
    }

    @Test
    void jobsWithoutSecretOutputsNeverTouchVault() {
        var action = action(null, false);
        var job = pendingJob(action);
        var request = request(action, Map.of());
        prepareWithOutput(job.getId(), request);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 0), List.of(statsWith(Map.of("a", "b"))));

        runner.run(job.getId(), request);

        assertThat(store.get(job.getId()).getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        verify(vault, never()).putKv(any(), any(), any());
    }
}
