package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesRestApi;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.dto.DeploymentCapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.gitimport.CapabilityGitImportRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CapabilityInitRunnerTest {

    private static final UUID DOCKER_ID = UUID.fromString("08c5b8de-5d4a-4116-a73f-1d1f616c7c70");
    private static final String DOCKER_REPO = "https://github.com/eclipse-slm/slm-dc-docker";
    private static final String K3S_REPO = "https://github.com/eclipse-slm/slm-dc-k3s";

    private CapabilitiesRestApi api;
    private ScheduledExecutorService executor;

    @BeforeEach
    void setUp() throws Exception {
        api = mock(CapabilitiesRestApi.class);
        when(api.createCapability(any())).thenReturn(new ResponseEntity<>(HttpStatus.CREATED));
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private static CapabilityDTOApi capability(UUID id, String name) {
        var capability = new DeploymentCapabilityDTOApi();
        capability.setId(id);
        capability.setName(name);
        return capability;
    }

    private void importReturns(String repositoryUrl, String ref, CapabilityDTOApi capability) {
        when(api.importCapabilityFromGit(new CapabilityGitImportRequest(repositoryUrl, ref, null)))
                .thenReturn(ResponseEntity.ok(capability));
    }

    private CapabilityInitRunner runner(List<String> rewrites, CapabilityInitEntry... entries) {
        return new CapabilityInitRunner(api, new RepositoryUrlRewriter(rewrites), List.of(entries));
    }

    @Test
    void referenceIsImportedThenStored() throws Exception {
        var docker = capability(DOCKER_ID, "Docker");
        importReturns(DOCKER_REPO, "1.1.0", docker);

        assertThat(runner(List.of(), new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null)).runPendingOnce())
                .isTrue();

        verify(api).createCapability(docker);
    }

    @Test
    void mixedFileStoresReferencesAndInlineEntries() throws Exception {
        var docker = capability(DOCKER_ID, "Docker");
        importReturns(DOCKER_REPO, "1.1.0", docker);
        var dummy = capability(UUID.randomUUID(), "Dummy");

        var runner = runner(List.of(),
                new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null),
                new CapabilityInitEntry.Inline(dummy));

        assertThat(runner.runPendingOnce()).isTrue();
        verify(api).createCapability(docker);
        verify(api).createCapability(dummy);
        verify(api, times(1)).importCapabilityFromGit(any());
    }

    @Test
    void newRefOfAnExistingCapabilityUpdatesItWithTheSameId() throws Exception {
        // the repository definition carries a fixed id: storing it again (new ref) updates the existing capability
        var v110 = capability(DOCKER_ID, "Docker");
        var v120 = capability(DOCKER_ID, "Docker");
        importReturns(DOCKER_REPO, "1.1.0", v110);
        importReturns(DOCKER_REPO, "1.2.0", v120);

        runner(List.of(), new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null)).runPendingOnce();
        runner(List.of(), new CapabilityInitEntry.Reference(DOCKER_REPO, "1.2.0", null)).runPendingOnce();

        verify(api).createCapability(v110);
        verify(api).createCapability(v120);
        assertThat(v120.getId()).isEqualTo(v110.getId());
    }

    @Test
    void failedEntryDoesNotStopOthersAndStaysPending() throws Exception {
        var docker = capability(DOCKER_ID, "Docker");
        importReturns(DOCKER_REPO, "1.1.0", docker);
        when(api.importCapabilityFromGit(new CapabilityGitImportRequest(K3S_REPO, "1.1.0", null)))
                .thenThrow(new RuntimeException("422 declares no playbookContract"));

        var k3s = new CapabilityInitEntry.Reference(K3S_REPO, "1.1.0", null);
        var runner = runner(List.of(), k3s, new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null));

        assertThat(runner.runPendingOnce()).isFalse();
        assertThat(runner.pending()).containsExactly(k3s);
        verify(api).createCapability(docker);
        assertThat(runner.completion()).isNotDone();
    }

    @Test
    void failedStoreIsRetried() throws Exception {
        var dummy = capability(UUID.randomUUID(), "Dummy");
        when(api.createCapability(dummy))
                .thenReturn(new ResponseEntity<>(HttpStatus.UNPROCESSABLE_CONTENT))
                .thenReturn(new ResponseEntity<>(HttpStatus.CREATED));
        var runner = runner(List.of(), new CapabilityInitEntry.Inline(dummy));

        assertThat(runner.runPendingOnce()).isFalse();
        assertThat(runner.runPendingOnce()).isTrue();
        assertThat(runner.completion()).isDone();
    }

    @Test
    void retriesPeriodicallyUntilAllSucceeded() throws Exception {
        var docker = capability(DOCKER_ID, "Docker");
        when(api.importCapabilityFromGit(new CapabilityGitImportRequest(DOCKER_REPO, "1.1.0", null)))
                .thenThrow(new RuntimeException("connection refused"))
                .thenThrow(new RuntimeException("connection refused"))
                .thenReturn(ResponseEntity.ok(docker));
        var runner = runner(List.of(), new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null));
        executor = Executors.newSingleThreadScheduledExecutor();

        runner.start(executor, Duration.ofMillis(20));

        runner.completion().get(10, TimeUnit.SECONDS);
        verify(api, times(3)).importCapabilityFromGit(any());
        verify(api).createCapability(docker);
        assertThat(runner.pending()).isEmpty();
    }

    @Test
    void retryDoesNotRunBeforeTheInterval() throws Exception {
        when(api.importCapabilityFromGit(any())).thenThrow(new RuntimeException("connection refused"));
        var runner = runner(List.of(), new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null));
        executor = Executors.newSingleThreadScheduledExecutor();

        runner.start(executor, Duration.ofHours(1));
        Thread.sleep(200);

        verify(api, times(1)).importCapabilityFromGit(any());
        verify(api, never()).createCapability(any());
    }

    @Test
    void repositoryUrlIsRewrittenBeforeImport() throws Exception {
        var mirror = "https://git.internal/mirror/slm-dc-docker";
        var docker = capability(DOCKER_ID, "Docker");
        importReturns(mirror, "1.1.0", docker);

        var runner = runner(List.of("https://github.com/eclipse-slm/=https://git.internal/mirror/"),
                new CapabilityInitEntry.Reference(DOCKER_REPO, "1.1.0", null));

        assertThat(runner.runPendingOnce()).isTrue();
        verify(api, atLeast(1)).importCapabilityFromGit(new CapabilityGitImportRequest(mirror, "1.1.0", null));
        verify(api).createCapability(docker);
    }
}
