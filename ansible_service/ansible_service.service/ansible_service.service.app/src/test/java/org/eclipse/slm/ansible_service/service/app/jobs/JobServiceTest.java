package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.JobPreparationException;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.eclipse.slm.ansible_service.service.app.context.SecretOutputs;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryRepository;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetHost;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class JobServiceTest {

    static final String ISSUER = "https://kc/realms/slm";

    AnsibleJobRepository jobs = mock(AnsibleJobRepository.class);
    OutboxEntryRepository outbox = mock(OutboxEntryRepository.class);
    JobRunner runner = mock(JobRunner.class);
    TaskExecutor executor = mock(TaskExecutor.class);
    /** Executor of the context resolution ({@code ansibleResolveExecutor}). */
    ExecutorService resolveExecutor = Executors.newCachedThreadPool();

    AnsibleServiceProperties props = new AnsibleServiceProperties(
            new AnsibleServiceProperties.Jobs(2, 20, "default-ee:1", List.of("default-ee", "ghcr.io/eclipse-slm/"),
                    1.0, 1024, 1000, 0, "/tmp/cache", 240, 4.0, 8192, 100),
            null, null);

    JobRunnerTest.RecordingTransactions tx = new JobRunnerTest.RecordingTransactions();
    List<Boolean> savedInTransaction = new ArrayList<>();

    PreparedContexts preparedContexts = new PreparedContexts();
    JobContextResolver resolver = spy(new JobContextResolver());
    VaultSecretReader vault = mock(VaultSecretReader.class);
    /** Execution targets lookup of resource management; replaced by tests that use a resourceId. */
    Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup = req -> { throw new AssertionError("no lookup"); };
    List<JobIdentity> lookupIdentities = new ArrayList<>();
    List<JobIdentity> vaultIdentities = new ArrayList<>();

    JobService service = service(executor, resolveExecutor, props);

    private JobService service(TaskExecutor jobExecutor, ExecutorService resolveExecutor,
                               AnsibleServiceProperties properties) {
        return new JobService(jobs, outbox, runner, jobExecutor, resolveExecutor, properties, tx, resolver,
                identity -> { lookupIdentities.add(identity); return req -> targetsLookup.apply(req); },
                identity -> { vaultIdentities.add(identity); return vault; }, preparedContexts);
    }

    @AfterEach
    void stopResolveExecutor() {
        resolveExecutor.shutdownNow();
    }

    {
        when(jobs.save(any())).thenAnswer(inv -> { savedInTransaction.add(tx.active); return inv.getArgument(0); });
        when(outbox.save(any())).thenAnswer(inv -> { savedInTransaction.add(tx.active); return inv.getArgument(0); });
    }

    JobIdentity identity = new JobIdentity("alice", ISSUER, "tok", false);

    private static AnsibleJobCreateRequest request(String repo, String playbook) {
        return new AnsibleJobCreateRequest(
                new AnsibleActionDTO(repo, "main", playbook, null, Set.of(), List.of(), null, false, null, null),
                null, "svc", Map.of("a", 1), Map.of("p", "pw-12345"), new JobCorrelation("deployment", "42"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc", "https://user:pw@host/r.git", "/etc/repo", "http://host/r.git", ""})
    void invalidRepoUrlsAreRejectedBeforeSaving(String repo) {
        assertThatThrownBy(() -> service.create(request(repo, "install.yml"), identity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("pw");
        verify(jobs, never()).save(any());
        verifyNoInteractions(outbox, executor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../x.yml", "/etc/x.yml"})
    void playbookOutsideRepositoryIsRejected(String playbook) {
        assertThatThrownBy(() -> service.create(request("https://git/r.git", playbook), identity))
                .isInstanceOf(IllegalArgumentException.class);
        verify(jobs, never()).save(any());
    }

    @Test
    void missingActionIsRejected() {
        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(null, null, null, null, null, null), identity))
                .isInstanceOf(IllegalArgumentException.class);
        verify(jobs, never()).save(any());
    }

    @Test
    void createStoresPendingJobOfIssuerWithoutSecretsAndSchedulesRunner() {
        var request = request("https://git/r.git", "install.yml");

        var job = service.create(request, identity);

        assertThat(job.getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
        assertThat(job.getOwner()).isEqualTo("alice");
        assertThat(job.getOwnerIssuer()).isEqualTo(ISSUER);
        assertThat(job.isSystemJob()).isFalse();
        assertThat(job.getImage()).isEqualTo("default-ee:1");
        assertThat(job.getCorrelationType()).isEqualTo("deployment");
        assertThat(job.getCorrelationId()).isEqualTo("42");
        assertThat(job.getServiceName()).isEqualTo("svc");
        assertThat(job.getRequestJson()).contains("install.yml").doesNotContain("pw-12345");
        verify(jobs).save(job);
        verify(outbox).save(any());
        assertThat(savedInTransaction).containsExactly(true, true);
        assertThat(tx.count).isEqualTo(1);
        var order = inOrder(resolver, jobs, runner, executor);
        order.verify(resolver).resolve(eq(request), any(), any(), eq(false));
        order.verify(jobs).save(job);
        order.verify(runner).register(job.getId());
        order.verify(executor).execute(any());
        assertThat(preparedContexts.size()).isEqualTo(1);
        assertThat(preparedContexts.take(job.getId())).hasValueSatisfying(ctx -> {
            assertThat(ctx.secretVars()).containsEntry("p", "pw-12345");
            assertThat(ctx.vars()).containsEntry("a", 1);
            assertThat(ctx.serviceName()).isEqualTo("svc");
        });
    }

    @Test
    void scheduledTaskRunsTheJobWithItsRequest() {
        var request = request("https://git/r.git", "install.yml");
        var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);

        var job = service.create(request, identity);

        verify(executor).execute(task.capture());
        task.getValue().run();
        verify(runner).run(job.getId(), request);
    }

    @Test
    void fullQueueFailsJobAtomicallyAndThrows() {
        doThrow(new TaskRejectedException("full")).when(executor).execute(any());
        var saved = new ArrayList<AnsibleJobEntity>();
        when(jobs.save(any())).thenAnswer(inv -> { saved.add(inv.getArgument(0)); return inv.getArgument(0); });

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOf(JobQueueFullException.class)
                .satisfies(e -> assertThat(((JobQueueFullException) e).getJobId()).isEqualTo(saved.get(0).getId()));

        var job = saved.get(0);
        assertThat(job.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(job.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(job.getErrorMessage()).isEqualTo("Job queue full");
        assertThat(job.getFinishedAt()).isNotNull();
        verify(outbox, times(2)).save(any());
        assertThat(tx.count).isEqualTo(2);
        verify(runner).unregister(job.getId());
        assertThat(preparedContexts.size()).isZero();
    }

    @Test
    void fullQueueStillThrowsIfFailedJobCannotBeStored() {
        doThrow(new TaskRejectedException("full")).when(executor).execute(any());
        when(outbox.save(any())).thenReturn(null).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOf(JobQueueFullException.class);
    }

    private static AnsibleJobCreateRequest request(AnsibleActionDTO action) {
        return new AnsibleJobCreateRequest(action, null, "svc", Map.of(), Map.of(), null);
    }

    private static AnsibleActionDTO action(String playbook, String image, Integer timeout, ContainerResources resources) {
        return new AnsibleActionDTO("https://git/r.git", "main", playbook, image, Set.of(), List.of(), null, false,
                timeout, resources);
    }

    @ParameterizedTest
    @ValueSource(strings = {"slm", "slm_secrets", "ansible_host", "ansible_become_pass", "inventory_hostname",
            "playbook_dir", "hostvars", "group_names"})
    void reservedVariableNamesAreRejectedAtCreateTime(String name) {
        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null,
                null, Map.of(name, "x"), null, null), identity))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(name);
        verify(jobs, never()).save(any());
        verifyNoInteractions(outbox, executor);
    }

    @Test
    void resourceWithoutConnectionTypesIsRejected() {
        var noTypes = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of(), List.of(), null,
                false, null, null);
        var nullTypes = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, null, List.of(), null,
                false, null, null);
        for (var action : List.of(noTypes, nullTypes)) {
            assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(action, targetsOf(UUID.randomUUID()),
                    null, null, null, null), identity))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("action.connectionTypes must not be empty when targets are set");
        }
        verify(jobs, never()).save(any());
        verifyNoInteractions(outbox, executor);
    }

    @Test
    void resourceWithConnectionTypesIsAccepted() {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of("ssh"), List.of(),
                null, false, null, null);
        var resourceId = UUID.randomUUID();
        targetsLookup = req -> targets(resourceId);
        assertThat(service.create(new AnsibleJobCreateRequest(action, targetsOf(resourceId), null, null, null, null),
                identity).getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
    }

    private void assertRejected(AnsibleJobCreateRequest request) {
        assertThatThrownBy(() -> service.create(request, identity)).isInstanceOf(IllegalArgumentException.class);
        verify(jobs, never()).save(any());
        verifyNoInteractions(outbox, executor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\\b.yml", "a\u0000b.yml", "-x.yml", "--help"})
    void dangerousPlaybooksAreRejected(String playbook) {
        assertRejected(request(action(playbook, null, null, null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"default-ee.evil.io/x:1", "default-eevil/x", "evil.io/ee:1", "ghcr.io/eclipse-slmx/ee:1"})
    void disallowedImagesAreRejected(String image) {
        assertRejected(request(action("install.yml", image, null, null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ghcr.io/eclipse-slm/ee:1", "default-ee:2", "default-ee@sha256:abc"})
    void allowedImagesAreAccepted(String image) {
        var job = service.create(request(action("install.yml", image, null, null)), identity);

        assertThat(job.getImage()).isEqualTo(image);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 241})
    void timeoutOutOfRangeIsRejected(int timeout) {
        assertRejected(request(action("install.yml", null, timeout, null)));
    }

    @Test
    void limitsAreInclusive() {
        var job = service.create(request(action("install.yml", null, 240, new ContainerResources(4.0, 8192L))), identity);

        assertThat(job.getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, -1.0, 4.01, Double.NaN, Double.POSITIVE_INFINITY})
    void cpusOutOfRangeAreRejected(double cpus) {
        assertRejected(request(action("install.yml", null, null, new ContainerResources(cpus, null))));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 8193})
    void memoryOutOfRangeIsRejected(long memory) {
        assertRejected(request(action("install.yml", null, null, new ContainerResources(null, memory))));
    }

    @Test
    void overlongFieldsAreRejected() {
        var longText = "x".repeat(256);
        assertRejected(new AnsibleJobCreateRequest(new AnsibleActionDTO("https://git/" + "r".repeat(1000) + ".git",
                "main", "install.yml", null, Set.of(), List.of(), null, false, null, null), null, null, null, null, null));
        assertRejected(new AnsibleJobCreateRequest(new AnsibleActionDTO("https://git/r.git", longText, "install.yml",
                null, Set.of(), List.of(), null, false, null, null), null, null, null, null, null));
        assertRejected(request(action(longText + ".yml", null, null, null)));
        assertRejected(request(action("install.yml", "ghcr.io/eclipse-slm/" + "e".repeat(500), null, null)));
        assertRejected(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, longText, null, null, null));
        assertRejected(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, null, null, null,
                new JobCorrelation(longText, "1")));
        assertRejected(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, null, null, null,
                new JobCorrelation("deployment", longText)));
    }

    @Test
    void maximumFieldLengthsAreAccepted() {
        var text = "x".repeat(255);
        var job = service.create(new AnsibleJobCreateRequest(new AnsibleActionDTO("https://git/r.git", text, text,
                        null, Set.of(), List.of(), null, false, null, null), null, text, null, null,
                new JobCorrelation(text, text)), identity);

        assertThat(job.getPlaybook()).hasSize(255);
    }

    @Test
    void tooLargeVarsAreRejected() {
        assertRejected(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, null,
                Map.of("big", "x".repeat(256 * 1024)), null, null));
    }

    @Test
    void tooManySecretVarsAreRejected() {
        var secrets = new java.util.HashMap<String, String>();
        for (var i = 0; i <= 100; i++) {
            secrets.put("s" + i, "value-" + i);
        }
        assertRejected(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, null, null, secrets, null));

        secrets.remove("s0");
        assertThat(service.create(new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, null, null,
                secrets, null), identity).getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
    }

    @Test
    void cancelOfPendingJobDelegatesToRunner() {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setStatus(AnsibleJobStatus.PENDING);
        when(runner.cancel(job.getId())).thenReturn(true);

        assertThat(service.cancel(job)).isTrue();
        verify(runner).cancel(job.getId());
    }

    @Test
    void listIsScopedToIssuer() {
        var mine = List.of(new AnsibleJobEntity());
        var all = List.of(new AnsibleJobEntity(), new AnsibleJobEntity());
        when(jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(ISSUER, "alice")).thenReturn(mine);
        when(jobs.findByOwnerIssuerOrderByCreatedAtDesc(ISSUER)).thenReturn(all);

        assertThat(service.list("alice", ISSUER, false)).isSameAs(mine);
        assertThat(service.list("alice", ISSUER, true)).isSameAs(all);
    }

    @Test
    void cancelOnlyForNonFinalJobs() {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setStatus(AnsibleJobStatus.SUCCESSFUL);
        assertThat(service.cancel(job)).isFalse();
        verify(runner, never()).cancel(any());

        job.setStatus(AnsibleJobStatus.RUNNING);
        when(runner.cancel(eq(job.getId()))).thenReturn(true);
        assertThat(service.cancel(job)).isTrue();
    }

    // --- context resolution at creation time

    private static ExecutionTargets targets(UUID resourceId) {
        return new ExecutionTargets(null, Map.of(), null, List.of(
                new ExecutionTargetHost("h1", resourceId, List.of(), "ssh", 22, "root", null, false)));
    }

    private static List<AnsibleJobTargetDTO> targetsOf(UUID... resourceIds) {
        return java.util.Arrays.stream(resourceIds).map(AnsibleJobTargetDTO::of).toList();
    }

    private static AnsibleJobCreateRequest resourceRequest(UUID resourceId) {
        return new AnsibleJobCreateRequest(new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null,
                Set.of("ssh"), List.of(), null, false, null, null), targetsOf(resourceId), "svc", Map.of(), Map.of(), null);
    }

    private void assertNothingCreated() {
        verify(jobs, never()).save(any());
        verifyNoInteractions(outbox, executor, runner);
        assertThat(preparedContexts.size()).isZero();
    }

    @Test
    void resolverRejectionCreatesNoJob() {
        doThrow(new JobPreparationException(AnsibleJobErrorCode.RESOURCE_NOT_FOUND, "Resource not there"))
                .when(resolver).resolve(any(), any(), any(), anyBoolean());

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo("Resource not there");
                    assertThat(e.getCause()).isNull();
                });
        assertNothingCreated();
    }

    @Test
    void resourceWithoutMatchingHostsIsRejected() {
        var resourceId = UUID.randomUUID();
        targetsLookup = req -> new ExecutionTargets(null, Map.of(), null, List.of());

        assertThatThrownBy(() -> service.create(resourceRequest(resourceId), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.getMessage())
                            .isEqualTo("No matching execution target found for the requested connection types");
                });
        assertNothingCreated();
    }

    @Test
    void unreachableResourceManagementIsRejectedWithoutExposingExceptionMessages() {
        targetsLookup = req -> { throw new IllegalStateException("No service instance, Bearer secret-token"); };

        assertThatThrownBy(() -> service.create(resourceRequest(UUID.randomUUID()), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
                    assertThat(e.getMessage()).doesNotContain("secret-token");
                    assertThat(e.getCause()).isNull();
                });
        assertNothingCreated();
    }

    @Test
    void deniedSecretRefIsRejected() {
        when(vault.kv("registries", "demo")).thenThrow(new IllegalStateException("permission denied, token s.abc"));
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of(),
                List.of(new NamedSecretRef("demo", "registries", "demo")), null, false, null, null);

        assertThatThrownBy(() -> service.create(request(action), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
                    assertThat(e.getMessage()).doesNotContain("s.abc");
                });
        assertNothingCreated();
    }

    @Test
    void systemJobSecretRefIsRejectedWithoutAllowedEngines() {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of(),
                List.of(new NamedSecretRef("demo", "registries", "xyz")), null, false, null, null);

        assertThatThrownBy(() -> service.create(request(action), new JobIdentity("svc", ISSUER, "tok", true)))
                .isInstanceOfSatisfying(JobRejectedException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
        verifyNoInteractions(vault);
        assertNothingCreated();
    }

    @Test
    void resolverIsCalledWithTheSystemFlagAndTheCallersIdentity() {
        var system = new JobIdentity("svc", ISSUER, "svc-tok", true);

        service.create(request("https://git/r.git", "install.yml"), system);
        service.create(request("https://git/r.git", "install.yml"), identity);

        verify(resolver).resolve(any(), any(), any(), eq(true));
        verify(resolver).resolve(any(), any(), any(), eq(false));
        assertThat(lookupIdentities).containsExactly(system, identity);
        assertThat(vaultIdentities).containsExactly(system, identity);
    }

    @Test
    void validationFailureDoesNotResolveTheContext() {
        assertThatThrownBy(() -> service.create(request("file:///etc", "install.yml"), identity))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(resolver, vault);
        assertThat(lookupIdentities).isEmpty();
    }

    @Test
    void strayIllegalArgumentOfResolverIsInternalErrorWithoutMessage() {
        // e.g. thrown deep inside Feign, Vault or Jackson: neither a problem of the request nor a safe message
        doThrow(new IllegalArgumentException("Bearer secret-token")).when(resolver)
                .resolve(any(), any(), any(), anyBoolean());

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
                    assertThat(e.getMessage()).isEqualTo("Unexpected error (IllegalArgumentException)");
                    assertThat(e.getCause()).isNull();
                });
        assertNothingCreated();
    }

    @Test
    void unexpectedResolverErrorIsInternalErrorWithoutMessage() {
        doThrow(new IllegalStateException("Bearer secret-token")).when(resolver).resolve(any(), any(), any(), anyBoolean());

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
                    assertThat(e.getMessage()).isEqualTo("Unexpected error (IllegalStateException)");
                    assertThat(e.getCause()).isNull();
                });
        assertNothingCreated();
    }

    @Test
    void failingSaveKeepsNoContext() {
        when(outbox.save(any())).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(executor);
        verify(runner, never()).register(any());
        assertThat(preparedContexts.size()).isZero();
    }

    @Test
    void unexpectedSchedulingFailureDiscardsTheContext() {
        doThrow(new IllegalStateException("executor broken")).when(executor).execute(any());
        var saved = new ArrayList<AnsibleJobEntity>();
        when(jobs.save(any())).thenAnswer(inv -> { saved.add(inv.getArgument(0)); return inv.getArgument(0); });

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOf(IllegalStateException.class);
        verify(runner).unregister(saved.get(0).getId());
        assertThat(preparedContexts.size()).isZero();
    }

    @Test
    void contextIsAvailableWhenTheScheduledTaskStarts() {
        var seen = new ArrayList<Boolean>();
        doAnswer(inv -> {
            // the task may start immediately on another thread: the context must already be there
            seen.add(preparedContexts.size() == 1);
            return null;
        }).when(executor).execute(any());

        service.create(request("https://git/r.git", "install.yml"), identity);

        assertThat(seen).containsExactly(true);
    }

    // --- token access

    private static AnsibleJobCreateRequest tokenAccessRequest(UUID resourceId) {
        return new AnsibleJobCreateRequest(new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null,
                Set.of("ssh"), List.of(new NamedSecretRef("demo", "registries", "demo")), null, true, null, null),
                targetsOf(resourceId), "svc", Map.of(), Map.of(), null);
    }

    @Test
    void tokenAccessIsRejectedBeforeAnyResolution() {
        targetsLookup = req -> { throw new AssertionError("resource management must not be called"); };

        assertThatThrownBy(() -> service.create(tokenAccessRequest(UUID.randomUUID()), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED);
                    assertThat(e.getMessage()).isEqualTo("tokenAccess is not supported yet");
                    assertThat(e.getCause()).isNull();
                });
        verifyNoInteractions(resolver, vault);
        assertThat(lookupIdentities).isEmpty();
        assertThat(vaultIdentities).isEmpty();
        assertNothingCreated();
    }

    @Test
    void tokenAccessIsRejectedEvenIfTheRestOfTheRequestIsInvalid() {
        var action = new AnsibleActionDTO("file:///etc", "main", "install.yml", null, Set.of(), List.of(), null, true,
                null, null);

        assertThatThrownBy(() -> service.create(request(action), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> assertThat(e.getErrorCode())
                        .isEqualTo(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED));
        verifyNoInteractions(resolver, vault);
    }

    // --- bounded, time-boxed context resolution

    private static AnsibleServiceProperties resolveProps(int maxConcurrentResolutions, int resolveTimeoutSeconds) {
        return new AnsibleServiceProperties(new AnsibleServiceProperties.Jobs(2, 20, "default-ee:1",
                List.of("default-ee"), 1.0, 1024, 1000, 0, "/tmp/cache", 240, 4.0, 8192, 100,
                maxConcurrentResolutions, resolveTimeoutSeconds), null, null);
    }

    @Test
    void contextIsResolvedOnTheResolveExecutor() {
        var resolvingThread = new AtomicReference<Thread>();
        doAnswer(inv -> { resolvingThread.set(Thread.currentThread()); return inv.callRealMethod(); })
                .when(resolver).resolve(any(), any(), any(), anyBoolean());

        service.create(request("https://git/r.git", "install.yml"), identity);

        assertThat(resolvingThread.get()).isNotNull().isNotSameAs(Thread.currentThread());
    }

    @Test
    void resolutionTimeoutCancelsTheResolutionAndCreatesNoJob() throws Exception {
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        doAnswer(inv -> {
            started.countDown();
            try {
                new CountDownLatch(1).await(); // hangs like an unanswered HTTP call
            } catch (InterruptedException e) {
                interrupted.countDown();
            }
            return null;
        }).when(resolver).resolve(any(), any(), any(), anyBoolean());
        var timeBoxed = service(executor, resolveExecutor, resolveProps(16, 1));

        var start = System.nanoTime();
        assertThatThrownBy(() -> timeBoxed.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
                    assertThat(e.getMessage()).isEqualTo("Resolving the job context timed out");
                    assertThat(e.getCause()).isNull();
                });
        var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(started.await(0, TimeUnit.SECONDS)).isTrue();
        assertThat(elapsedMillis).isBetween(900L, 5000L);
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).as("resolution interrupted").isTrue();
        assertNothingCreated();
    }

    @Test
    void saturatedResolveExecutorRejectsWithoutResolving() {
        var saturated = mock(ExecutorService.class);
        when(saturated.submit(any(java.util.concurrent.Callable.class)))
                .thenThrow(new RejectedExecutionException("saturated"));
        var bounded = service(executor, saturated, props);

        assertThatThrownBy(() -> bounded.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
                    assertThat(e.getMessage()).isEqualTo("Too many concurrent job submissions");
                    assertThat(e.getCause()).isNull();
                });
        verifyNoInteractions(resolver, vault);
        assertNothingCreated();
    }

    @Test
    void fullJobQueueIsRejectedBeforeResolving() throws Exception {
        var jobExecutor = new ThreadPoolTaskExecutor();
        jobExecutor.setCorePoolSize(1);
        jobExecutor.setMaxPoolSize(1);
        jobExecutor.setQueueCapacity(1);
        jobExecutor.initialize();
        var release = new CountDownLatch(1);
        var running = new CountDownLatch(1);
        try {
            jobExecutor.execute(() -> { running.countDown(); awaitQuietly(release); });
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            jobExecutor.execute(() -> awaitQuietly(release)); // queue full now
            var preChecked = service(jobExecutor, resolveExecutor, props);

            assertThatThrownBy(() -> preChecked.create(request("https://git/r.git", "install.yml"), identity))
                    .isInstanceOfSatisfying(JobQueueFullException.class, e -> assertThat(e.getJobId()).isNull());
            verifyNoInteractions(resolver, vault);
            assertThat(lookupIdentities).isEmpty();
            verify(jobs, never()).save(any());
            verifyNoInteractions(outbox, runner);
            assertThat(preparedContexts.size()).isZero();
        } finally {
            release.countDown();
            jobExecutor.shutdown();
        }
    }

    @Test
    void jobQueueWithRemainingCapacityIsAccepted() {
        var jobExecutor = new ThreadPoolTaskExecutor();
        jobExecutor.setCorePoolSize(1);
        jobExecutor.setMaxPoolSize(1);
        jobExecutor.setQueueCapacity(1);
        jobExecutor.initialize();
        try {
            var job = service(jobExecutor, resolveExecutor, props).create(request("https://git/r.git", "install.yml"),
                    identity);
            assertThat(job.getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
        } finally {
            jobExecutor.shutdown();
        }
    }

    @Test
    void preparationErrorOnTheResolveThreadKeepsItsErrorCode() {
        var resolvingThread = new AtomicReference<Thread>();
        doAnswer(inv -> {
            resolvingThread.set(Thread.currentThread());
            throw new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED, "Access denied");
        }).when(resolver).resolve(any(), any(), any(), anyBoolean());

        assertThatThrownBy(() -> service.create(request("https://git/r.git", "install.yml"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
                    assertThat(e.getMessage()).isEqualTo("Access denied");
                    assertThat(e.getCause()).isNull();
                });
        assertThat(resolvingThread.get()).isNotSameAs(Thread.currentThread());
        assertNothingCreated();
    }

    @Test
    void interruptedCallerCancelsTheResolution() throws Exception {
        var started = new CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        doAnswer(inv -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                cancelled.set(true);
            }
            return null;
        }).when(resolver).resolve(any(), any(), any(), anyBoolean());
        var failure = new AtomicReference<Throwable>();
        var caller = new Thread(() -> {
            try {
                service.create(request("https://git/r.git", "install.yml"), identity);
            } catch (Throwable t) {
                failure.set(t);
            }
        });

        caller.start();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(5000);

        assertThat(failure.get()).isInstanceOfSatisfying(JobRejectedException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR));
        resolveExecutor.shutdown();
        assertThat(resolveExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(cancelled).isTrue();
        assertNothingCreated();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------ secretOutputPath

    private JobService serviceWithOutputPrefixes(String... prefixes) {
        return new JobService(jobs, outbox, runner, executor, resolveExecutor, props, tx, resolver,
                identity -> req -> targetsLookup.apply(req), identity -> vault, preparedContexts,
                new SecretOutputs(List.of(prefixes)));
    }

    private AnsibleJobCreateRequest requestWithOutput(String path) {
        return new AnsibleJobCreateRequest(action("install.yml", null, null, null), null, "svc", Map.of(), Map.of(),
                null, path);
    }

    @Test
    void secretOutputPathIsAuthenticatedKeptInRequestJsonAndHandedToTheRunnerContext() {
        var svc = serviceWithOutputPrefixes("resources");

        var job = svc.create(requestWithOutput("resources/c1"), identity);

        verify(vault).ensureAuthenticated();
        assertThat(job.getRequestJson()).contains("resources/c1");
        assertThat(preparedContexts.takeOutputWriter(job.getId())).hasValueSatisfying(
                w -> assertThat(w.target()).isEqualTo(new SecretOutputs.Target("resources", "c1")));
    }

    @Test
    void jobWithoutSecretOutputPathHasNoWriter() {
        var job = serviceWithOutputPrefixes("resources").create(request("https://git/r.git", "install.yml"), identity);

        assertThat(preparedContexts.takeOutputWriter(job.getId())).isEmpty();
        verify(vault, never()).ensureAuthenticated();
    }

    @Test
    void invalidSecretOutputPathIsRejectedBeforeAnyDependencyIsCalled() {
        var svc = serviceWithOutputPrefixes("resources");

        assertThatThrownBy(() -> svc.create(requestWithOutput("resources/../credentials/x"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
        verify(jobs, never()).save(any());
        verifyNoInteractions(vault, outbox, executor);
        assertThat(vaultIdentities).isEmpty();
    }

    @Test
    void secretOutputPathOutsideAllowlistIsDenied() {
        var svc = serviceWithOutputPrefixes("resources");

        for (var path : List.of("credentials/x", "other/x")) {
            assertThatThrownBy(() -> svc.create(requestWithOutput(path), identity))
                    .isInstanceOfSatisfying(JobRejectedException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
        }
        // default service: no prefixes configured (props has no security section) -> fail closed
        assertThatThrownBy(() -> service.create(requestWithOutput("resources/x"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
        verify(jobs, never()).save(any());
    }

    @Test
    void failingVaultLoginRejectsTheJobAndStoresNothing() {
        doThrow(new IllegalStateException("jwt eyJsecret")).when(vault).ensureAuthenticated();

        assertThatThrownBy(() -> serviceWithOutputPrefixes("resources").create(requestWithOutput("resources/c1"), identity))
                .isInstanceOfSatisfying(JobRejectedException.class, e -> {
                    assertThat(e.getErrorCode()).isIn(AnsibleJobErrorCode.SECRET_ACCESS_DENIED,
                            AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
                    assertThat(e.getMessage()).doesNotContain("eyJsecret");
                });
        verify(jobs, never()).save(any());
        assertThat(preparedContexts.size()).isZero();
    }

    private static AnsibleActionDTO sshAction() {
        return new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of("ssh"), List.of(),
                null, false, null, null);
    }

    @Test
    void tooManyResourcesAreRejected() {
        var ids = java.util.stream.IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID()).toArray(UUID[]::new);

        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(sshAction(), targetsOf(ids), null, null,
                null, null), identity))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("targets must not contain more than 50");
        verify(jobs, never()).save(any());
    }

    @Test
    void nullDuplicateAndIdlessTargetsAreRejected() {
        var id = UUID.randomUUID();
        var withNull = new java.util.ArrayList<AnsibleJobTargetDTO>();
        withNull.add(null);

        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(sshAction(), withNull, null, null, null,
                null), identity)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("null");
        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(sshAction(),
                List.of(new AnsibleJobTargetDTO(null, null)), null, null, null, null), identity))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(sshAction(),
                List.of(AnsibleJobTargetDTO.of(id, "a"), AnsibleJobTargetDTO.of(id)), null, null, null, null), identity))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate");
        assertThatThrownBy(() -> service.create(new AnsibleJobCreateRequest(sshAction(),
                List.of(AnsibleJobTargetDTO.of(id, " ")), null, null, null, null), identity))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("groups");
        verify(jobs, never()).save(any());
    }

    @Test
    void resourcesWithinLimitAreAcceptedAndAllLinkedToTheJob() {
        var ids = java.util.stream.IntStream.range(0, 50).mapToObj(i -> UUID.randomUUID()).toArray(UUID[]::new);
        targetsLookup = req -> targets(ids[0]);

        var created = service.create(new AnsibleJobCreateRequest(sshAction(), targetsOf(ids), null, null, null, null),
                identity);

        assertThat(created.getStatus()).isEqualTo(AnsibleJobStatus.PENDING);
        assertThat(created.getResourceIds()).containsExactly(ids);
    }

    @Test
    void storedRequestJsonKeepsTargetsWithGroups() {
        var id = UUID.randomUUID();
        targetsLookup = req -> targets(id);

        var created = service.create(new AnsibleJobCreateRequest(sshAction(), List.of(AnsibleJobTargetDTO.of(id, "g1")),
                null, null, null, null), identity);

        assertThat(created.getRequestJson()).contains(id.toString()).contains("\"groups\":[\"g1\"]");
    }
}
