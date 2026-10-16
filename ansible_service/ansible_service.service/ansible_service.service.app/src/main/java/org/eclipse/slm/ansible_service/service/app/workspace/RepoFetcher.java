package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Fetches a git ref, resolves it to a commit and returns the working tree files. Cached per repo@commit. */
public class RepoFetcher {

    public record FetchedRepo(String commitId, Map<String, byte[]> files) {
    }

    public static class RepoFetchException extends RuntimeException {
        public RepoFetchException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Path cacheDir;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public RepoFetcher(Path cacheDir) {
        this.cacheDir = cacheDir;
    }

    public FetchedRepo fetch(String repoUrl, String ref, String username, String password) {
        var repoDir = this.cacheDir.resolve(Integer.toHexString(repoUrl.hashCode()));
        synchronized (this.locks.computeIfAbsent(repoUrl, k -> new Object())) {
            try {
                var credentials = username == null ? null : new UsernamePasswordCredentialsProvider(username, password);
                Git git;
                if (Files.exists(repoDir.resolve(".git"))) {
                    git = Git.open(repoDir.toFile());
                    git.fetch().setRemote("origin").setCredentialsProvider(credentials)
                            .setRefSpecs("+refs/heads/*:refs/remotes/origin/*", "+refs/tags/*:refs/tags/*").call();
                } else {
                    git = Git.cloneRepository().setURI(repoUrl).setDirectory(repoDir.toFile())
                            .setCredentialsProvider(credentials).setNoCheckout(true).call();
                }
                try (git) {
                    var commit = resolve(git, ref);
                    git.checkout().setName(commit.getName()).setForced(true).call();
                    return new FetchedRepo(commit.getName(), readTree(repoDir));
                }
            } catch (RepoFetchException e) {
                throw e;
            } catch (Exception e) {
                throw new RepoFetchException("Failed to fetch '" + repoUrl + "' at '" + ref + "': " + e.getMessage(), e);
            }
        }
    }

    private ObjectId resolve(Git git, String ref) throws Exception {
        for (var candidate : new String[]{"refs/remotes/origin/" + ref, "refs/tags/" + ref, ref}) {
            var id = git.getRepository().resolve(candidate + "^{commit}");
            if (id != null) {
                return id;
            }
        }
        throw new RepoFetchException("Ref '" + ref + "' not found", null);
    }

    private Map<String, byte[]> readTree(Path root) throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        var realRoot = root.toRealPath();
        try (var walk = Files.walk(root)) {
            for (var path : walk.sorted(Comparator.naturalOrder()).toList()) {
                var rel = root.relativize(path).toString().replace('\\', '/');
                if (rel.isEmpty() || rel.equals(".git") || rel.startsWith(".git/") || Files.isDirectory(path)) {
                    continue;
                }
                // Never follow symlinks: a malicious repo could otherwise exfiltrate host files.
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(realRoot)) {
                    continue;
                }
                files.put(rel, Files.readAllBytes(path));
            }
        }
        return files;
    }
}
