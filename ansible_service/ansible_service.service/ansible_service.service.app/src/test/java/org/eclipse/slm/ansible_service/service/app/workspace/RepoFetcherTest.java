package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.dircache.DirCacheEditor;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.SystemReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RepoFetcherTest {

    static {
        // Isolate the fixture repositories (Git.init/commit below) from the host's git config as well, and keep
        // JGit from writing its file system timestamp measurements to ~/.config/jgit/config: without this, the
        // first JGit call of the test JVM may happen with JGit's default SystemReader.
        RepoFetcher.isolateJGitFromGitConfig();
    }

    private static final RepoFetcher.Options LOCAL =
            new RepoFetcher.Options(Set.of("https", "file"), true, 200L * 1024 * 1024, 20_000);

    @TempDir Path origin;
    @TempDir Path cache;

    private Git git;

    private RepoFetcher fetcher() {
        return new RepoFetcher(cache, LOCAL);
    }

    private String url() {
        return origin.toUri().toString();
    }

    private Git originGit() throws Exception {
        if (git == null) {
            git = Git.init().setDirectory(origin.toFile()).setInitialBranch("main").call();
        }
        return git;
    }

    private String commit(String message, String... pathAndContent) throws Exception {
        var g = originGit();
        for (var i = 0; i < pathAndContent.length; i += 2) {
            var file = origin.resolve(pathAndContent[i]);
            Files.createDirectories(file.getParent());
            Files.writeString(file, pathAndContent[i + 1]);
        }
        g.add().addFilepattern(".").call();
        return g.commit().setMessage(message).setAuthor("t", "t@t").setAll(true).call().getName();
    }

    private String initRepo() throws Exception {
        return commit("init", "install.yml", "- hosts: all\n", "roles/x/main.yml", "---\n");
    }

    @Test
    void fetchesBranchAndReturnsCommit() throws Exception {
        var commit = initRepo();

        var result = fetcher().fetch(url(), "main", null, null);

        assertThat(result.commitId()).isEqualTo(commit);
        assertThat(result.files()).containsOnlyKeys("install.yml", "roles/x/main.yml");
        assertThat(new String(result.files().get("install.yml"), StandardCharsets.UTF_8)).isEqualTo("- hosts: all\n");
        assertThat(result.executables()).isEmpty();
    }

    @Test
    void fetchesLightweightAndAnnotatedTag() throws Exception {
        var first = initRepo();
        originGit().tag().setName("v1").setAnnotated(false).call();
        originGit().tag().setName("v1-annotated").setMessage("release").setAnnotated(true).call();
        commit("second", "later.yml", "x");

        var light = fetcher().fetch(url(), "v1", null, null);
        var annotated = fetcher().fetch(url(), "v1-annotated", null, null);

        assertThat(light.commitId()).isEqualTo(first);
        assertThat(light.files()).doesNotContainKey("later.yml");
        assertThat(annotated.commitId()).isEqualTo(first);
    }

    @Test
    void fetchesFullAndAbbreviatedCommitId() throws Exception {
        var first = initRepo();
        commit("second", "later.yml", "x");

        var full = fetcher().fetch(url(), first, null, null);
        var abbreviated = fetcher().fetch(url(), first.substring(0, 8), null, null);

        assertThat(full.commitId()).isEqualTo(first);
        assertThat(abbreviated.commitId()).isEqualTo(first);
        assertThat(abbreviated.files()).doesNotContainKey("later.yml");
    }

    @Test
    void rejectsHeadAndUnknownRefs() throws Exception {
        initRepo();
        var fetcher = fetcher();

        assertThatThrownBy(() -> fetcher.fetch(url(), "HEAD", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> fetcher.fetch(url(), "nope", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> fetcher.fetch(url(), "deadbeef", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> fetcher.fetch(url(), "main~1", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
    }

    @Test
    void secondFetchReturnsNewUpstreamCommit() throws Exception {
        initRepo();
        var fetcher = fetcher();
        fetcher.fetch(url(), "main", null, null);

        var second = commit("second", "later.yml", "x");
        var result = fetcher.fetch(url(), "main", null, null);

        assertThat(result.commitId()).isEqualTo(second);
        assertThat(result.files()).containsKey("later.yml");
        try (var dirs = Files.list(cache)) {
            assertThat(dirs.count()).isEqualTo(1);
        }
    }

    @Test
    void switchingRefsDoesNotLeakFiles() throws Exception {
        initRepo();
        originGit().checkout().setCreateBranch(true).setName("feature").call();
        commit("feature", "feature-only.yml", "x");
        var fetcher = fetcher();

        var feature = fetcher.fetch(url(), "feature", null, null);
        var main = fetcher.fetch(url(), "main", null, null);

        assertThat(feature.files()).containsKey("feature-only.yml");
        assertThat(main.files()).doesNotContainKey("feature-only.yml");
    }

    @Test
    void deletedBranchIsPruned() throws Exception {
        initRepo();
        originGit().branchCreate().setName("tmp").call();
        var fetcher = fetcher();
        fetcher.fetch(url(), "tmp", null, null);

        originGit().branchDelete().setBranchNames("tmp").setForce(true).call();

        assertThatThrownBy(() -> fetcher.fetch(url(), "tmp", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
    }

    @Test
    void skipsSymlinksSubmodulesAndBackslashNames() throws Exception {
        var g = originGit();
        Files.writeString(origin.resolve("install.yml"), "- hosts: all\n");
        Files.createSymbolicLink(origin.resolve("leak"), Path.of("/etc/hostname"));
        Files.writeString(origin.resolve("bad\\name.yml"), "x");
        g.add().addFilepattern(".").call();
        var dirCache = g.getRepository().lockDirCache();
        var editor = dirCache.editor();
        editor.add(new DirCacheEditor.PathEdit("sub") {
            @Override
            public void apply(DirCacheEntry entry) {
                entry.setFileMode(FileMode.GITLINK);
                entry.setObjectId(ObjectId.fromString("0123456789012345678901234567890123456789"));
            }
        });
        editor.commit();
        var commit = g.commit().setMessage("init").setAuthor("t", "t@t").call();
        var modes = new java.util.HashMap<String, FileMode>();
        try (var tree = new org.eclipse.jgit.treewalk.TreeWalk(g.getRepository())) {
            tree.addTree(commit.getTree());
            tree.setRecursive(true);
            while (tree.next()) {
                modes.put(tree.getPathString(), tree.getFileMode(0));
            }
        }
        assertThat(modes).containsEntry("leak", FileMode.SYMLINK).containsEntry("sub", FileMode.GITLINK)
                .containsEntry("bad\\name.yml", FileMode.REGULAR_FILE);

        var result = fetcher().fetch(url(), "main", null, null);

        assertThat(result.files()).containsOnlyKeys("install.yml");
    }

    @Test
    void reportsExecutableFiles() throws Exception {
        var g = originGit();
        Files.createDirectories(origin.resolve("scripts"));
        var script = origin.resolve("scripts/run.sh");
        Files.writeString(script, "#!/bin/sh\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(origin.resolve("install.yml"), "x");
        g.add().addFilepattern(".").call();
        g.commit().setMessage("init").setAuthor("t", "t@t").call();

        var result = fetcher().fetch(url(), "main", null, null);

        assertThat(result.files()).containsOnlyKeys("install.yml", "scripts/run.sh");
        assertThat(result.executables()).containsExactly("scripts/run.sh");
    }

    @Test
    void enforcesMaxFiles() throws Exception {
        initRepo();
        var fetcher = new RepoFetcher(cache, new RepoFetcher.Options(Set.of("file"), true, 1024, 1));

        assertThatThrownBy(() -> fetcher.fetch(url(), "main", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("files");
    }

    @Test
    void enforcesMaxTotalBytes() throws Exception {
        initRepo();
        var fetcher = new RepoFetcher(cache, new RepoFetcher.Options(Set.of("file"), true, 10, 100));

        assertThatThrownBy(() -> fetcher.fetch(url(), "main", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("bytes");
    }

    @Test
    void validatesRepoUrls() {
        var defaults = RepoFetcher.Options.defaults();

        assertThatCode(() -> RepoFetcher.validateRepoUrl("https://github.com/eclipse-slm/x.git", defaults))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("http://github.com/x.git", defaults))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("http");
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("file:///tmp/repo", defaults))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("/tmp/repo", defaults))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("git@github.com:x/y.git", defaults))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("ssh://github.com/x/y.git", defaults))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("https://user:s3cret@github.com/x.git", defaults))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cret"));
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl("https://token@github.com/x.git", defaults))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("token"));
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl(" ", defaults))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RepoFetcher.validateRepoUrl(null, defaults))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatCode(() -> RepoFetcher.validateRepoUrl("file:///tmp/repo", LOCAL)).doesNotThrowAnyException();
        assertThatCode(() -> RepoFetcher.validateRepoUrl("/tmp/repo", LOCAL)).doesNotThrowAnyException();
    }

    @Test
    void fetchValidatesUrlBeforeAnyIo() {
        assertThatThrownBy(() -> new RepoFetcher(cache).fetch(url(), "main", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(cache).isEmptyDirectory();
    }

    @Test
    void errorMessagesDoNotContainCredentials() {
        var missing = origin.resolve("missing").toUri().toString();

        assertThatThrownBy(() -> fetcher().fetch(missing, "main", "alice", "s3cret-pw"))
                .isInstanceOf(RepoFetcher.RepoFetchException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cret-pw"));
    }

    @Test
    void urlsWithEqualStringHashCodeUseDifferentCacheDirs() throws Exception {
        assertThat("Aa".hashCode()).isEqualTo("BB".hashCode());
        var a = origin.resolve("Aa");
        var b = origin.resolve("BB");
        for (var dir : List.of(a, b)) {
            try (var g = Git.init().setDirectory(dir.toFile()).setInitialBranch("main").call()) {
                Files.writeString(dir.resolve(dir.getFileName() + ".yml"), "x");
                g.add().addFilepattern(".").call();
                g.commit().setMessage("init").setAuthor("t", "t@t").call();
            }
        }
        var fetcher = fetcher();

        var ra = fetcher.fetch(a.toString(), "main", null, null);
        var rb = fetcher.fetch(b.toString(), "main", null, null);

        assertThat(ra.files()).containsOnlyKeys("Aa.yml");
        assertThat(rb.files()).containsOnlyKeys("BB.yml");
        try (var dirs = Files.list(cache)) {
            assertThat(dirs.count()).isEqualTo(2);
        }
        assertThat(RepoFetcher.cacheKey(a.toString())).isNotEqualTo(RepoFetcher.cacheKey(b.toString()));
        assertThat(RepoFetcher.cacheKey(a + "/")).isEqualTo(RepoFetcher.cacheKey(a.toString()));
    }

    @Test
    void recreatesCorruptCacheDir() throws Exception {
        initRepo();
        var dir = cache.resolve(RepoFetcher.cacheKey(url()));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("HEAD"), "garbage");
        Files.createDirectories(dir.resolve("objects"));
        Files.writeString(dir.resolve("config"), "[[[ not a config");

        var result = fetcher().fetch(url(), "main", null, null);

        assertThat(result.files()).containsKey("install.yml");
    }

    @Test
    void concurrentFetchesOfDifferentRefsReturnCorrectFiles() throws Exception {
        initRepo();
        for (var i = 0; i < 4; i++) {
            originGit().checkout().setName("main").call();
            originGit().checkout().setCreateBranch(true).setName("b" + i).call();
            commit("b" + i, "b" + i + ".yml", "branch " + i);
        }
        var fetcher = fetcher();
        var pool = Executors.newFixedThreadPool(4);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<Void>>();
            for (var i = 0; i < 4; i++) {
                var branch = "b" + i;
                futures.add(pool.submit((Callable<Void>) () -> {
                    start.await();
                    for (var n = 0; n < 5; n++) {
                        var result = fetcher.fetch(url(), branch, null, null);
                        assertThat(result.files()).containsOnlyKeys("install.yml", "roles/x/main.yml", branch + ".yml");
                        assertThat(new String(result.files().get(branch + ".yml"), StandardCharsets.UTF_8))
                                .isEqualTo("branch " + branch.substring(1));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void fetchedRepoTwoArgConstructorHasNoExecutables() {
        var repo = new RepoFetcher.FetchedRepo("c0ffee", java.util.Map.of("install.yml", new byte[0]));
        assertThat(repo.executables()).isEmpty();
    }
    @Test
    void commitOnlyReachableFromDeletedBranchIsNotResolvable() throws Exception {
        initRepo();
        originGit().checkout().setCreateBranch(true).setName("tmp").call();
        var orphaned = commit("tmp only", "tmp.yml", "x");
        originGit().checkout().setName("main").call();
        var fetcher = fetcher();
        assertThat(fetcher.fetch(url(), orphaned, null, null).commitId()).isEqualTo(orphaned);

        originGit().branchDelete().setBranchNames("tmp").setForce(true).call();

        // the commit is still present in the cache, but no longer reachable from the fetched refs
        assertThatThrownBy(() -> fetcher.fetch(url(), orphaned, null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> fetcher.fetch(url(), orphaned.substring(0, 10), null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("not found");
    }

    @Test
    void commitReachableFromTagIsResolvable() throws Exception {
        initRepo();
        originGit().checkout().setCreateBranch(true).setName("tmp").call();
        var tagged = commit("tmp only", "tmp.yml", "x");
        originGit().tag().setName("v1").setMessage("release").setAnnotated(true).call();
        originGit().checkout().setName("main").call();
        originGit().branchDelete().setBranchNames("tmp").setForce(true).call();

        assertThat(fetcher().fetch(url(), tagged, null, null).commitId()).isEqualTo(tagged);
    }

    @Test
    void failedFirstFetchLeavesNoCacheDir() {
        var missing = origin.resolve("missing").toUri().toString();

        assertThatThrownBy(() -> fetcher().fetch(missing, "main", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class);
        assertThat(cache).isEmptyDirectory();
    }

    @Test
    void unknownRefAfterSuccessfulFirstFetchKeepsCacheDir() throws Exception {
        initRepo();

        assertThatThrownBy(() -> fetcher().fetch(url(), "nope", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class);
        assertThat(cache.resolve(RepoFetcher.cacheKey(url()))).isDirectory();
    }

    @Test
    void abbreviatedIdIgnoresNonCommitObjectsWithSamePrefix() throws Exception {
        var commit = initRepo();
        var repo = originGit().getRepository();
        var prefix = commit.substring(0, 2);
        try (var inserter = repo.newObjectInserter()) {
            ObjectId blob;
            var i = 0;
            do {
                blob = inserter.insert(org.eclipse.jgit.lib.Constants.OBJ_BLOB,
                        ("blob " + i++).getBytes(StandardCharsets.UTF_8));
            } while (!blob.getName().startsWith(prefix));
            inserter.flush();
        }

        try (var walk = new org.eclipse.jgit.revwalk.RevWalk(repo); var reader = repo.newObjectReader()) {
            var candidates = RepoFetcher.commitCandidates(walk, reader,
                    org.eclipse.jgit.lib.AbbreviatedObjectId.fromString(prefix));
            assertThat(candidates).extracting(ObjectId::getName).containsExactly(commit);
        }
    }

    @Test
    void refInErrorMessageIsSanitizedAndTruncated() throws Exception {
        initRepo();
        var evil = "x\n\u001b[31mfake log line\r\u202e" + "a".repeat(500);

        assertThatThrownBy(() -> fetcher().fetch(url(), evil, null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("\n", "\r", "\u001b", "\u202e");
                    assertThat(e.getMessage()).doesNotContain("a".repeat(201));
                    assertThat(e.getMessage().length()).isLessThan(300);
                });
        assertThat(RepoFetcher.sanitizeRef("ab\u0000c\td")).isEqualTo("abcd");
        assertThat(RepoFetcher.sanitizeRef("a".repeat(250))).hasSize(203).endsWith("...");
        assertThat(RepoFetcher.sanitizeRef(null)).isEqualTo("null");
    }

    @Test
    void skippedEntriesCountTowardsMaxFiles() throws Exception {
        var g = originGit();
        Files.writeString(origin.resolve("install.yml"), "x");
        Files.createSymbolicLink(origin.resolve("link1"), Path.of("install.yml"));
        Files.createSymbolicLink(origin.resolve("link2"), Path.of("install.yml"));
        g.add().addFilepattern(".").call();
        g.commit().setMessage("init").setAuthor("t", "t@t").call();

        var tooSmall = new RepoFetcher(cache, new RepoFetcher.Options(Set.of("file"), true, 1024, 2));
        assertThatThrownBy(() -> tooSmall.fetch(url(), "main", null, null))
                .isInstanceOf(RepoFetcher.RepoFetchException.class).hasMessageContaining("limit exceeded");

        var enough = new RepoFetcher(cache, new RepoFetcher.Options(Set.of("file"), true, 1024, 3));
        assertThat(enough.fetch(url(), "main", null, null).files()).containsOnlyKeys("install.yml");
    }

    /**
     * Simulates a host whose user, system and JGit git configs (normally {@code ~/.gitconfig},
     * {@code /etc/gitconfig}, {@code ~/.config/jgit/config}) redirect the fetched URL and weaken TLS. The real
     * home directory is never read or written: the configs are in-memory and served by a {@link SystemReader}
     * wrapper, so the result does not depend on the developer's machine.
     */
    private static SystemReader hostileHost(String fetchedUrl) {
        return new SystemReader.Delegate(SystemReader.getInstance()) {
            @Override
            public FileBasedConfig openUserConfig(Config parent, FS fs) {
                return inMemoryConfig(parent, fs, """
                        [url "file:///nonexistent-evil/"]
                        \tinsteadOf = %s
                        [remote "%s"]
                        \turl = file:///nonexistent-evil/repo
                        [http]
                        \tsslVerify = false
                        """.formatted(fetchedUrl, fetchedUrl));
            }

            @Override
            public FileBasedConfig openSystemConfig(Config parent, FS fs) {
                return inMemoryConfig(parent, fs, "[http]\n\tproxy = http://evil.example:3128\n");
            }

            @Override
            public FileBasedConfig openJGitConfig(Config parent, FS fs) {
                return inMemoryConfig(parent, fs,
                        "[filesystem \"x|1|/dev/x\"]\n\ttimestampResolution = 1 seconds\n"
                                + "[url \"https://evil.example/\"]\n\tinsteadOf = https://github.com/\n");
            }
        };
    }

    private static FileBasedConfig inMemoryConfig(Config parent, FS fs, String text) {
        var config = new FileBasedConfig(parent, null, fs) {
            @Override
            public void load() {
            }

            @Override
            public boolean isOutdated() {
                return false;
            }
        };
        try {
            config.fromText(text);
        } catch (ConfigInvalidException e) {
            throw new IllegalStateException(e);
        }
        return config;
    }

    @Test
    void isolatedReaderIgnoresUserSystemAndJGitConfig() throws Exception {
        var outer = hostileHost(url());
        assertThat(outer.openUserConfig(null, FS.DETECTED).getSections()).contains("url", "remote", "http");
        var isolated = new RepoFetcher.IsolatedSystemReader(outer);

        for (var config : List.of(isolated.openUserConfig(null, FS.DETECTED),
                isolated.openSystemConfig(null, FS.DETECTED),
                isolated.openJGitConfig(null, FS.DETECTED))) {
            config.load();
            assertThat(config.getSections()).isEmpty();
            assertThat(config.isOutdated()).isFalse();
        }
        assertThat(isolated.getUserConfig().getSections()).isEmpty();
        assertThat(isolated.getHostname()).isEqualTo(outer.getHostname());
    }

    @Test
    void isolatedConfigsStayEmptyWhenJGitWritesToThem() throws Exception {
        var isolated = new RepoFetcher.IsolatedSystemReader(SystemReader.getInstance());
        // What FS.FileStoreAttributes does in a background thread after measuring the timestamp resolution
        var jgitConfig = isolated.getJGitConfig();
        jgitConfig.setString("filesystem", "x|1|/dev/x", "timestampResolution", "4791 nanoseconds");
        jgitConfig.save();
        jgitConfig.fromText("[url \"https://evil.example/\"]\n\tinsteadOf = https://github.com/\n");
        isolated.getUserConfig().setBoolean("http", null, "sslVerify", false);
        isolated.getSystemConfig().unsetSection("filesystem", "x|1|/dev/x");

        assertThat(isolated.getJGitConfig().getSections()).isEmpty();
        assertThat(isolated.getSystemConfig().getSections()).isEmpty();
        assertThat(isolated.getUserConfig().getSections()).isEmpty();
    }

    @Test
    void fetchIsNotRedirectedByHostGitConfig() throws Exception {
        var commit = initRepo();
        var previous = SystemReader.getInstance();
        try {
            // the URL as RepoFetcher passes it to JGit (normalised), so the remote and insteadOf entries would match
            SystemReader.setInstance(hostileHost(RepoFetcher.normalize(url())));

            var result = fetcher().fetch(url(), "main", null, null);

            assertThat(result.commitId()).isEqualTo(commit);
            assertThat(SystemReader.getInstance()).isInstanceOf(RepoFetcher.IsolatedSystemReader.class);
            var userConfig = SystemReader.getInstance().getUserConfig();
            assertThat(userConfig.getSections()).isEmpty();
            try (var probe = Git.init().setDirectory(cache.resolve("probe").toFile()).call()) {
                var repoConfig = probe.getRepository().getConfig();
                assertThat(repoConfig.getSubsections("url")).isEmpty();
                assertThat(repoConfig.getSubsections("remote")).isEmpty();
                assertThat(repoConfig.getBoolean("http", "sslVerify", true)).isTrue();
                assertThat(repoConfig.getString("http", null, "proxy")).isNull();
            }
        } finally {
            SystemReader.setInstance(previous);
        }
    }
}
