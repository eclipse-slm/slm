package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RepoFetcherTest {

    @TempDir Path origin;
    @TempDir Path cache;

    private String initRepo() throws Exception {
        try (var git = Git.init().setDirectory(origin.toFile()).setInitialBranch("main").call()) {
            Files.writeString(origin.resolve("install.yml"), "- hosts: all\n");
            Files.createDirectories(origin.resolve("roles/x"));
            Files.writeString(origin.resolve("roles/x/main.yml"), "---\n");
            git.add().addFilepattern(".").call();
            return git.commit().setMessage("init").setAuthor("t", "t@t").call().getName();
        }
    }

    @Test
    void checksOutBranchAndReturnsCommit() throws Exception {
        var commit = initRepo();

        var result = new RepoFetcher(cache).fetch(origin.toUri().toString(), "main", null, null);

        assertThat(result.commitId()).isEqualTo(commit);
        assertThat(result.files()).containsKeys("install.yml", "roles/x/main.yml");
        assertThat(result.files().keySet()).noneMatch(p -> p.startsWith(".git"));
    }

    @Test
    void reusesCacheForSameCommit() throws Exception {
        initRepo();
        var fetcher = new RepoFetcher(cache);

        fetcher.fetch(origin.toUri().toString(), "main", null, null);
        var second = fetcher.fetch(origin.toUri().toString(), "main", null, null);

        assertThat(second.files()).containsKey("install.yml");
        try (var dirs = Files.list(cache)) {
            assertThat(dirs.count()).isEqualTo(1);
        }
    }

    @Test
    void unknownRefFails() throws Exception {
        initRepo();

        assertThatThrownBy(() -> new RepoFetcher(cache).fetch(origin.toUri().toString(), "nope", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class);
    }

    @Test
    void skipsSymbolicLinks() throws Exception {
        try (var git = Git.init().setDirectory(origin.toFile()).setInitialBranch("main").call()) {
            Files.writeString(origin.resolve("install.yml"), "- hosts: all\n");
            Files.createSymbolicLink(origin.resolve("leak"), Path.of("/etc/hostname"));
            git.add().addFilepattern(".").call();
            git.commit().setMessage("init").setAuthor("t", "t@t").call();
        }

        var result = new RepoFetcher(cache).fetch(origin.toUri().toString(), "main", null, null);

        assertThat(result.files()).containsKey("install.yml");
        assertThat(result.files()).doesNotContainKey("leak");
    }
}
