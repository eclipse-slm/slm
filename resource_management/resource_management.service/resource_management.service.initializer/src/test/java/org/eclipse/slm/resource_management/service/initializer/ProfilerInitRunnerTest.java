package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.profiler.ProfilerDTOApi;
import org.eclipse.slm.resource_management.features.profiler.ProfilerRestApi;
import org.eclipse.slm.resource_management.features.profiler.gitimport.ProfilerGitImportRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProfilerInitRunnerTest {

    private static final UUID FACTS_ID = UUID.fromString("24729ce0-a405-4b54-ab42-0b71011ad900");
    private static final String FACTS_REPO = "https://github.com/eclipse-slm/slm-pr-ansible-facts";
    private static final String WEBCAMS_REPO = "https://github.com/eclipse-slm/slm-pr-webcams";

    private ProfilerRestApi api;
    private ScheduledExecutorService executor;

    @BeforeEach
    void setUp() {
        api = mock(ProfilerRestApi.class);
        when(api.createProfiler(any())).thenReturn(ResponseEntity.ok().build());
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private static ProfilerDTOApi profiler(UUID id, String name) {
        var profiler = new ProfilerDTOApi(id);
        profiler.setName(name);
        profiler.setPlaybookContract("1.0");
        return profiler;
    }

    private ProfilerInitRunner runner(List<String> rewrites, ProfilerInitEntry... entries) {
        return new ProfilerInitRunner(api, new RepositoryUrlRewriter(rewrites), List.of(entries));
    }

    @Test
    void referenceIsImportedThenStored() {
        var facts = profiler(FACTS_ID, "ansible-facts");
        when(api.importProfilerFromGit(new ProfilerGitImportRequest(FACTS_REPO, "1.2.0", null)))
                .thenReturn(ResponseEntity.ok(facts));

        assertThat(runner(List.of(), new ProfilerInitEntry.Reference(FACTS_REPO, "1.2.0", null)).runPendingOnce())
                .isTrue();

        verify(api).createProfiler(facts);
    }

    @Test
    void inlineEntryIsStoredWithoutImport() {
        var inline = profiler(UUID.randomUUID(), "dev");

        assertThat(runner(List.of(), new ProfilerInitEntry.Inline(inline)).runPendingOnce()).isTrue();

        verify(api).createProfiler(inline);
        verify(api, never()).importProfilerFromGit(any());
    }

    @Test
    void missingTagStaysPendingWithoutStoppingOthersAndIsRetriedUntilItExists() throws Exception {
        var facts = profiler(FACTS_ID, "ansible-facts");
        when(api.importProfilerFromGit(new ProfilerGitImportRequest(FACTS_REPO, "1.2.0", null)))
                .thenReturn(ResponseEntity.ok(facts));
        var webcams = profiler(UUID.randomUUID(), "webcams");
        when(api.importProfilerFromGit(new ProfilerGitImportRequest(WEBCAMS_REPO, "1.1.0", null)))
                .thenThrow(new RuntimeException("404 Branch or tag '1.1.0' not found"))
                .thenReturn(ResponseEntity.ok(webcams));
        var webcamsEntry = new ProfilerInitEntry.Reference(WEBCAMS_REPO, "1.1.0", null);
        var runner = runner(List.of(), webcamsEntry, new ProfilerInitEntry.Reference(FACTS_REPO, "1.2.0", null));

        assertThat(runner.runPendingOnce()).isFalse();
        assertThat(runner.pending()).containsExactly(webcamsEntry);
        verify(api).createProfiler(facts);
        assertThat(runner.completion()).isNotDone();

        executor = Executors.newSingleThreadScheduledExecutor();
        runner.start(executor, Duration.ofMillis(20));
        runner.completion().get(10, TimeUnit.SECONDS);
        verify(api).createProfiler(webcams);
        verify(api, atLeast(2)).importProfilerFromGit(new ProfilerGitImportRequest(WEBCAMS_REPO, "1.1.0", null));
    }

    @Test
    void repositoryUrlIsRewritten() {
        var facts = profiler(FACTS_ID, "ansible-facts");
        when(api.importProfilerFromGit(new ProfilerGitImportRequest("https://git.local/mirror/slm-pr-ansible-facts",
                "1.2.0", null))).thenReturn(ResponseEntity.ok(facts));

        assertThat(runner(List.of("https://github.com/eclipse-slm/=https://git.local/mirror/"),
                new ProfilerInitEntry.Reference(FACTS_REPO, "1.2.0", null)).runPendingOnce()).isTrue();

        verify(api).createProfiler(facts);
    }

    @Test
    void shippedInitFileReferencesBothProfilerRepositories() throws Exception {
        String content;
        try (var in = getClass().getResourceAsStream("/init/profiler.json")) {
            content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        var entries = ProfilerInitFile.parse(content, Map.of(), new ObjectMapper());

        // the target runtime probe first: it runs on every new remote access, the other profilers pick their image
        // from its result
        assertThat(entries).containsExactly(
                new ProfilerInitEntry.Reference(FACTS_REPO, "2.2.0", "profiler-probe.json"),
                new ProfilerInitEntry.Reference(FACTS_REPO, "2.2.0", null),
                new ProfilerInitEntry.Reference(WEBCAMS_REPO, "2.0.0", null));
    }

    @Test
    void inlineEntriesAreParsedWithPlaceholders() throws Exception {
        var content = """
                [{"id": "%s", "name": "dev", "playbookContract": "1.0",
                  "action": {"actionClass": "AnsibleAction", "repo": "https://example.org/p.git", "ref": "main",
                             "playbook": "run.yml", "image": "ghcr.io/eclipse-slm/ansible-ee-x:${slm.version}"}}]
                """.formatted(FACTS_ID);

        var entries = ProfilerInitFile.parse(content, Map.of(InitPlaceholders.SLM_VERSION, "1.5.0"), new ObjectMapper());

        assertThat(entries).hasSize(1);
        var inline = ((ProfilerInitEntry.Inline) entries.get(0)).profiler();
        assertThat(inline.getId()).isEqualTo(FACTS_ID);
        assertThat(inline.getPlaybookContract()).isEqualTo("1.0");
        assertThat(((org.eclipse.slm.resource_management.features.profiler.AnsibleAction) inline.getAction()).getImage())
                .isEqualTo("ghcr.io/eclipse-slm/ansible-ee-x:1.5.0");
    }

    @Test
    void referenceWithoutRefIsRejected() {
        var content = "[{\"repositoryUrl\": \"" + FACTS_REPO + "\"}]";

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> ProfilerInitFile.parse(content, Map.of(), new ObjectMapper()))
                .isInstanceOf(java.io.IOException.class);
    }
}
