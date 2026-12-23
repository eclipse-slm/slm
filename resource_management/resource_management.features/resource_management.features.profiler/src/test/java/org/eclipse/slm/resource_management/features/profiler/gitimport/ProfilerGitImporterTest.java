package org.eclipse.slm.resource_management.features.profiler.gitimport;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.jgit.api.Git;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.profiler.AnsibleAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ProfilerGitImporterTest {

    @TempDir
    Path sourceRepoDir;

    @TempDir
    Path tempRoot;

    private ProfilerGitImporter importer;
    private String repoUri;
    private Git sourceGit;
    private String fixture;

    @BeforeEach
    void setUp() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/gitimport/profiler.json")) {
            fixture = new String(in.readAllBytes());
        }
        sourceGit = Git.init().setDirectory(sourceRepoDir.toFile()).setInitialBranch("main").call();
        commitFile("profiler.json", fixture);
        sourceGit.tag().setName("1.2.0").call();

        importer = new ProfilerGitImporter(JsonMapper.builder().findAndAddModules().build());
        importer.tempRoot = tempRoot;
        repoUri = sourceRepoDir.toUri().toString();
    }

    private void commitFile(String name, String content) throws Exception {
        Files.writeString(sourceRepoDir.resolve(name), content);
        sourceGit.add().addFilepattern(name).call();
        sourceGit.commit().setMessage("add " + name).setSign(false).call();
    }

    private ProfilerImportException failure(Runnable call) {
        var e = catchThrowableOfType(call::run, ProfilerImportException.class);
        assertThat(e).as("expected ProfilerImportException").isNotNull();
        return e;
    }

    private HttpStatus statusOf(Runnable call) {
        return HttpStatus.valueOf(failure(call).getStatusCode().value());
    }

    @Test
    void importFillsRepoRefAndImageTagFromTheImportedTag() {
        var profiler = importer.fetch(repoUri, "1.2.0", "profiler.json");

        assertThat(profiler.getId()).isEqualTo(UUID.fromString("24729ce0-a405-4b54-ab42-0b71011ad900"));
        assertThat(profiler.getName()).isEqualTo("ansible-facts");
        assertThat(profiler.getPlaybookContract()).isEqualTo("1.0");
        var action = (AnsibleAction) profiler.getAction();
        assertThat(action.getRepo()).isEqualTo(repoUri);
        assertThat(action.getRef()).isEqualTo("1.2.0");
        assertThat(action.getPlaybook()).isEqualTo("run.yml");
        assertThat(action.getImage()).isEqualTo("ghcr.io/eclipse-slm/ansible-ee-pr-ansible-facts:1.2.0");
        assertThat(action.getConnectionTypes()).containsExactly(ConnectionType.ssh);
    }

    @Test
    void explicitRepoAndRefAreKept() throws Exception {
        commitFile("explicit.json", fixture.replace("\"playbook\"",
                "\"repo\": \"https://example.org/other.git\", \"ref\": \"9.9.9\", \"playbook\""));

        var action = (AnsibleAction) importer.fetch(repoUri, "main", "explicit.json").getAction();

        assertThat(action.getRepo()).isEqualTo("https://example.org/other.git");
        assertThat(action.getRef()).isEqualTo("9.9.9");
    }

    @Test
    void missingPlaybookContractIsRejectedWith422() throws Exception {
        commitFile("nocontract.json", fixture.replace("\"playbookContract\": \"1.0\",", ""));

        var e = failure(() -> importer.fetch(repoUri, "main", "nocontract.json"));

        assertThat(e.getStatusCode().value()).isEqualTo(422);
        assertThat(e.getReason()).contains("Profiler 'ansible-facts' declares no playbookContract");
    }

    @Test
    void unsupportedPlaybookContractIsRejectedWith422() throws Exception {
        commitFile("future.json", fixture.replace("\"1.0\"", "\"2.0\""));

        assertThat(statusOf(() -> importer.fetch(repoUri, "main", "future.json")))
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void definitionWithoutIdOrActionIsRejected() throws Exception {
        commitFile("noid.json", fixture.replace("\"id\": \"24729ce0-a405-4b54-ab42-0b71011ad900\",", ""));
        commitFile("noaction.json", "{\"id\": \"24729ce0-a405-4b54-ab42-0b71011ad900\", \"name\": \"x\"}");

        assertThat(failure(() -> importer.fetch(repoUri, "main", "noid.json")).getReason())
                .contains("declares no profiler id");
        assertThat(statusOf(() -> importer.fetch(repoUri, "main", "noaction.json")))
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void unknownRefAndMissingFileAre404() {
        assertThat(statusOf(() -> importer.fetch(repoUri, "9.9.9", "profiler.json"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(() -> importer.fetch(repoUri, "main", "missing.json"))).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void nonHttpRepositoryUrlIsRejectedWith400() {
        assertThat(statusOf(() -> importer.importProfiler(new ProfilerGitImportRequest(repoUri, "main", null))))
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void cloneDirectoriesAreRemoved() throws Exception {
        importer.fetch(repoUri, "main", "profiler.json");
        statusOf(() -> importer.fetch(repoUri, "main", "missing.json"));

        try (var entries = Files.list(tempRoot)) {
            assertThat(entries).isEmpty();
        }
    }
}
