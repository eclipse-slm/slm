package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.launcher.*;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.ansible_service.service.app.workspace.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
                    "slm-admin", "ansible-service"));

    JobRunner runner;

    @BeforeEach
    void setUp() {
        when(jobs.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))));
        when(jobs.save(any())).thenAnswer(inv -> { AnsibleJobEntity e = inv.getArgument(0); store.put(e.getId(), e); return e; });
        when(events.findByJobIdOrderByCounterAsc(any())).thenReturn(List.of());
        when(repoFetcher.fetch(any(), any(), any(), any())).thenReturn(
                new RepoFetcher.FetchedRepo("c0ffee", Map.of("install.yml", "- hosts: all\n".getBytes())));
        runner = runner(req -> { throw new AssertionError(); });
    }

    private JobRunner runner(Function<ExecutionTargetsRequest, ExecutionTargets> lookup) {
        return new JobRunner(jobs, events, logs, outbox, repoFetcher, launcher, hub, props,
                new JobContextResolver(), identity -> lookup, identity -> vault,
                new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder()));
    }

    private static JobIdentity identity() {
        return new JobIdentity("alice", ISSUER, "tok", false);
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

        runner.run(job.getId(), request(action, Map.of()), identity());

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorMessage()).isNull();
        assertThat(done.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(JobMapper.toDto(done).recap()).containsEntry("h1", new HostRecap(1, 0, 0, 0, 0, 0, 0));
        assertThat(done.getCommitId()).isEqualTo("c0ffee");
        assertThat(done.getContainerId()).isEqualTo("cid");
        assertThat(done.getStartedAt()).isNotNull();
        assertThat(done.getFinishedAt()).isNotNull();
        verify(outbox, atLeast(3)).save(any());  // PREPARING, RUNNING, SUCCESSFUL
        verify(events).save(any());
        verify(hub).complete(job.getId(), "SUCCESSFUL");
    }

    @Test
    void nonZeroExitCodeFailsWithPlaybookFailed() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2),
                List.of(event(3, "runner_on_failed", "h1", "boom", true, "fatal: [h1]")));

        runner.run(job.getId(), request(action, null), identity());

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
        runner.run(job1.getId(), new AnsibleJobCreateRequest(action, null, null, null, null, null), identity());
        assertThat(store.get(job1.getId()).getStatus()).isEqualTo(AnsibleJobStatus.TIMED_OUT);

        var job2 = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.CANCELED, -1), List.of());
        runner.run(job2.getId(), new AnsibleJobCreateRequest(action, null, null, null, null, null), identity());
        assertThat(store.get(job2.getId()).getStatus()).isEqualTo(AnsibleJobStatus.CANCELED);
    }

    @Test
    void disallowedImageFailsBeforeStart() {
        var action = action("evil.io/ee:1", false);
        var job = pendingJob(action);

        runner.run(job.getId(), request(action, null), identity());

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.IMAGE_NOT_ALLOWED);
        verify(launcher, never()).start(any(), any(), any(), any());
    }

    @Test
    void tokenAccessIsRejectedInThisVersion() {
        var action = action(null, true);
        var job = pendingJob(action);

        runner.run(job.getId(), request(action, null), identity());

        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED);
    }

    @Test
    void repoFailureFailsWithRepoCloneFailed() {
        var action = action(null, false);
        var job = pendingJob(action);
        when(repoFetcher.fetch(any(), any(), any(), any())).thenThrow(new RepoFetcher.RepoFetchException("nope pw-12345", null));

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")), identity());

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

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")), identity());

        verify(hub).publish(job.getId(), "value=********");
    }

    // --- addendum 1: task and host are masked
    @Test
    void taskAndHostOfEventsAreMasked() {
        var action = action(null, false);
        var job = pendingJob(action);
        startReturns(new JobHandle.Result(JobHandle.Outcome.COMPLETED, 2),
                List.of(event(1, "runner_on_failed", "host-pw-12345", "set pw-12345", true, "x")));

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")), identity());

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

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")), identity());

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

        runner.run(job.getId(), request(action, Map.of("p", "pw-12345")), identity());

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

        runner.run(job.getId(), request(action, null), identity());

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

        runner.run(job.getId(), request(action, null), identity());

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

        runner.run(job.getId(), request(action, null), identity());

        var done = store.get(job.getId());
        assertThat(done.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(done.getErrorMessage()).isEqualTo("Unexpected error (RuntimeException)").doesNotContain("secret-token");
    }

    @Test
    void preparationErrorCodeIsTakenOverUnchanged() {
        var action = action(null, false);
        var job = pendingJob(action);
        var failingRunner = runner(req -> { throw new IllegalStateException("No service instance, Bearer secret-token"); });

        failingRunner.run(job.getId(), new AnsibleJobCreateRequest(action, UUID.randomUUID(), null, null, null, null),
                identity());

        var done = store.get(job.getId());
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(done.getErrorMessage()).doesNotContain("secret-token");
        verify(launcher, never()).start(any(), any(), any(), any());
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

        runner.run(job.getId(), request(action, null), identity());

        assertThat(awaited).containsExactly(true, true);
        assertThat(store.get(job.getId()).getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
    }
}
