package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryRepository;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.task.TaskExecutor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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

    AnsibleServiceProperties props = new AnsibleServiceProperties(
            new AnsibleServiceProperties.Jobs(2, 20, "default-ee:1", List.of("default-ee"), 1.0, 1024, 1000, 0, "/tmp/cache"),
            null, null);

    JobService service = new JobService(jobs, outbox, runner, executor, props);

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
        verify(executor).execute(any());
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
}
