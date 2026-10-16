package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.AbbreviatedObjectId;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Fetches a git ref and returns the files of the resolved commit's tree (no checkout).
 *
 * <h2>Cache</h2>
 * One bare repository per repository URL under {@code cacheDir/<sha256(normalised url)>}. The URL is
 * normalised by trimming whitespace and stripping trailing {@code /} only ({@code x} and {@code x.git} are
 * different cache entries). Every call fetches from the caller's URL with the caller's credentials
 * ({@code +refs/heads/*:refs/remotes/origin/*}, {@code +refs/tags/*:refs/tags/*}, deleted refs pruned);
 * no remote is stored in the cache repository. A failed fetch fails the call, cached objects are never
 * served without a successful fetch. A cache directory that cannot be opened is deleted and re-created.
 *
 * <h2>Refs</h2>
 * Resolved in this order: branch ({@code refs/remotes/origin/<ref>}), tag ({@code refs/tags/<ref>}, peeled to
 * its commit), commit id (7-40 hex digits, abbreviated ids must be unique). {@code HEAD}, revision expressions
 * ({@code main~1}, ...) and anything else are rejected. Only commits reachable from the fetched branches and
 * tags are supported: a commit id is resolved against the objects present in the cache, other commits fail
 * with "not found".
 *
 * <h2>Files</h2>
 * Regular and executable files are returned (executables are additionally listed in
 * {@link FetchedRepo#executables()}). Symlinks, submodules (gitlinks) and paths that contain a backslash or a
 * {@code .}/{@code ..} segment are skipped with a WARN log. {@link Options#maxFiles()} and
 * {@link Options#maxTotalBytes()} limit the returned files.
 *
 * <h2>Concurrency</h2>
 * Calls for the same URL are serialised while the cache repository is opened, fetched and the ref is resolved.
 * Reading the tree of the resolved commit happens outside the lock with a per-call {@link Repository}
 * instance: git objects are immutable, a concurrent fetch only adds objects and updates refs, and objects are
 * never deleted because JGit's fetch does not run gc and {@code gc.auto=0} is set on the cache repository.
 * The only exception is the re-creation of a cache directory that cannot be opened; a read running
 * concurrently with it fails with {@link RepoFetchException}. The cache directory must not be shared between
 * processes.
 */
public class RepoFetcher {

    private static final Logger LOG = LoggerFactory.getLogger(RepoFetcher.class);

    private static final Pattern COMMIT_ID = Pattern.compile("^[0-9a-fA-F]{7,40}$");
    private static final int FETCH_TIMEOUT_SECONDS = 300;

    /**
     * Result of a fetch. {@code files} maps tree paths ('/'-separated) to content, {@code executables} lists the
     * paths of {@code files} that have the executable bit in git.
     */
    public record FetchedRepo(String commitId, Map<String, byte[]> files, Set<String> executables) {

        public FetchedRepo {
            files = files == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(files));
            executables = executables == null ? Set.of() : Set.copyOf(executables);
        }

        public FetchedRepo(String commitId, Map<String, byte[]> files) {
            this(commitId, files, Set.of());
        }
    }

    /**
     * Limits and URL policy.
     *
     * @param allowedSchemes URL schemes allowed for remote repositories (lower case, e.g. {@code https});
     *                       scp-like URLs ({@code host:path}) count as {@code ssh}
     * @param allowLocal     whether {@code file:} URLs and plain paths are allowed (tests only)
     * @param maxTotalBytes  maximum sum of the sizes of all returned files
     * @param maxFiles       maximum number of returned files
     */
    public record Options(Set<String> allowedSchemes, boolean allowLocal, long maxTotalBytes, int maxFiles) {

        public Options {
            allowedSchemes = allowedSchemes == null ? Set.of()
                    : allowedSchemes.stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
            if (maxTotalBytes <= 0 || maxFiles <= 0) {
                throw new IllegalArgumentException("maxTotalBytes and maxFiles must be positive");
            }
        }

        /** {@code https} only, no local repositories, 200 MB, 20,000 files. */
        public static Options defaults() {
            return new Options(Set.of("https"), false, 200L * 1024 * 1024, 20_000);
        }
    }

    public static class RepoFetchException extends RuntimeException {
        public RepoFetchException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Path cacheDir;
    private final Options options;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public RepoFetcher(Path cacheDir) {
        this(cacheDir, Options.defaults());
    }

    public RepoFetcher(Path cacheDir, Options options) {
        this.cacheDir = cacheDir;
        this.options = options;
    }

    /**
     * Validates a repository URL without any I/O.
     *
     * @throws IllegalArgumentException if the URL is empty, unparsable, contains user info, uses a scheme not in
     *                                  {@link Options#allowedSchemes()} or is local while
     *                                  {@link Options#allowLocal()} is false. The message never contains the URL.
     */
    public static void validateRepoUrl(String repoUrl, Options options) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new IllegalArgumentException("Repository URL must not be empty");
        }
        URIish uri;
        try {
            uri = new URIish(normalize(repoUrl));
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Repository URL is invalid");
        }
        if (uri.getUser() != null || uri.getPass() != null) {
            throw new IllegalArgumentException(
                    "Repository URL must not contain user info, pass username and password separately");
        }
        var scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        var local = "file".equals(scheme) || (scheme == null && (uri.getHost() == null || uri.getHost().isEmpty()));
        if (local) {
            if (!options.allowLocal()) {
                throw new IllegalArgumentException("Local repository URLs are not allowed");
            }
            return;
        }
        if (scheme == null) {
            scheme = "ssh";
        }
        if (!options.allowedSchemes().contains(scheme)) {
            throw new IllegalArgumentException("Repository URL scheme '" + scheme + "' is not allowed (allowed: "
                    + options.allowedSchemes().stream().sorted().collect(Collectors.joining(", ")) + ")");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("Repository URL must contain a host");
        }
    }

    /** Trims and strips trailing '/'. */
    static String normalize(String repoUrl) {
        var url = repoUrl.trim();
        while (url.endsWith("/") && url.length() > 1) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    /** SHA-256 hex of the normalised URL, used as cache directory name and lock key. */
    static String cacheKey(String repoUrl) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(normalize(repoUrl).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** URL without user info, for messages and logs. */
    private static String redact(String repoUrl) {
        try {
            return new URIish(normalize(repoUrl)).setUser(null).setPass(null).toString();
        } catch (URISyntaxException | RuntimeException e) {
            return "<invalid url>";
        }
    }

    /**
     * Fetches {@code ref} from {@code repoUrl} and returns the files of the resolved commit.
     *
     * @throws IllegalArgumentException if the URL is not allowed (see {@link #validateRepoUrl})
     * @throws RepoFetchException       if fetching fails, the ref is not found or a limit is exceeded
     */
    public FetchedRepo fetch(String repoUrl, String ref, String username, String password) {
        validateRepoUrl(repoUrl, this.options);
        var url = normalize(repoUrl);
        var key = cacheKey(url);
        var repoDir = this.cacheDir.resolve(key);
        Repository repo = null;
        try {
            ObjectId commitId;
            synchronized (this.locks.computeIfAbsent(key, k -> new Object())) {
                repo = openOrInit(repoDir);
                var credentials = username == null ? null : new UsernamePasswordCredentialsProvider(username,
                        password == null ? "" : password);
                new Git(repo).fetch()
                        .setRemote(url)
                        .setCredentialsProvider(credentials)
                        .setRefSpecs(new RefSpec("+refs/heads/*:refs/remotes/origin/*"),
                                new RefSpec("+refs/tags/*:refs/tags/*"))
                        .setRemoveDeletedRefs(true)
                        .setTimeout(FETCH_TIMEOUT_SECONDS)
                        .call();
                commitId = resolve(repo, ref);
            }
            return readCommit(repo, commitId);
        } catch (RepoFetchException e) {
            throw e;
        } catch (Exception e) {
            throw new RepoFetchException("Failed to fetch '" + redact(url) + "' at '" + ref + "': "
                    + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()), e);
        } finally {
            if (repo != null) {
                repo.close();
            }
        }
    }

    private Repository openOrInit(Path repoDir) throws Exception {
        if (Files.exists(repoDir)) {
            try {
                var repo = new FileRepositoryBuilder().setGitDir(repoDir.toFile()).setBare().setMustExist(true).build();
                if (repo.isBare() && repo.getObjectDatabase().exists()) {
                    return repo;
                }
                repo.close();
                LOG.warn("Cache repository {} is not a bare git repository, re-creating it", repoDir);
            } catch (Exception e) {
                LOG.warn("Cannot open cache repository {}, re-creating it: {}", repoDir, e.toString());
            }
            deleteRecursively(repoDir);
        }
        Files.createDirectories(repoDir.getParent());
        var repo = Git.init().setBare(true).setGitDir(repoDir.toFile()).call().getRepository();
        var config = repo.getConfig();
        config.setInt(ConfigConstants.CONFIG_GC_SECTION, null, ConfigConstants.CONFIG_KEY_AUTO, 0);
        config.save();
        return repo;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            for (var path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static ObjectId resolve(Repository repo, String ref) throws IOException {
        if (ref == null || ref.isBlank() || ref.equals(Constants.HEAD)
                || !Repository.isValidRefName(Constants.R_HEADS + ref)) {
            throw notFound(ref);
        }
        try (var walk = new RevWalk(repo)) {
            for (var name : new String[]{Constants.R_REMOTES + "origin/" + ref, Constants.R_TAGS + ref}) {
                var found = repo.exactRef(name);
                if (found != null) {
                    return peelToCommit(walk, found.getObjectId(), ref);
                }
            }
            if (COMMIT_ID.matcher(ref).matches()) {
                try (var reader = repo.newObjectReader()) {
                    var candidates = reader.resolve(AbbreviatedObjectId.fromString(ref.toLowerCase(Locale.ROOT)));
                    if (candidates.size() > 1) {
                        throw new RepoFetchException("Ref '" + ref + "' is ambiguous", null);
                    }
                    if (candidates.size() == 1) {
                        return peelToCommit(walk, candidates.iterator().next(), ref);
                    }
                }
            }
        }
        throw notFound(ref);
    }

    private static ObjectId peelToCommit(RevWalk walk, ObjectId id, String ref) throws IOException {
        var object = walk.peel(walk.parseAny(id));
        if (object instanceof RevCommit commit) {
            return commit.copy();
        }
        throw notFound(ref);
    }

    private static RepoFetchException notFound(String ref) {
        return new RepoFetchException("Ref '" + ref + "' not found", null);
    }

    private FetchedRepo readCommit(Repository repo, ObjectId commitId) throws IOException {
        var files = new LinkedHashMap<String, byte[]>();
        var executables = new LinkedHashSet<String>();
        long totalBytes = 0;
        try (var walk = new RevWalk(repo); var reader = repo.newObjectReader(); var tree = new TreeWalk(reader)) {
            tree.addTree(walk.parseCommit(commitId).getTree());
            tree.setRecursive(true);
            while (tree.next()) {
                var path = tree.getPathString();
                var mode = tree.getFileMode(0);
                if (mode == FileMode.SYMLINK) {
                    LOG.warn("Skipping symbolic link in repository: {}", path);
                    continue;
                }
                if (mode == FileMode.GITLINK) {
                    LOG.warn("Skipping submodule in repository: {}", path);
                    continue;
                }
                if (mode != FileMode.REGULAR_FILE && mode != FileMode.EXECUTABLE_FILE) {
                    LOG.warn("Skipping unsupported tree entry in repository: {}", path);
                    continue;
                }
                if (!isSafePath(path)) {
                    LOG.warn("Skipping file with unsupported name in repository: {}", path);
                    continue;
                }
                if (files.size() >= this.options.maxFiles()) {
                    throw new RepoFetchException("Repository has more than " + this.options.maxFiles()
                            + " files (limit exceeded)", null);
                }
                var objectId = tree.getObjectId(0);
                totalBytes += reader.getObjectSize(objectId, Constants.OBJ_BLOB);
                if (totalBytes > this.options.maxTotalBytes()) {
                    throw new RepoFetchException("Repository files exceed " + this.options.maxTotalBytes()
                            + " bytes (limit exceeded)", null);
                }
                try (var in = reader.open(objectId, Constants.OBJ_BLOB).openStream()) {
                    files.put(path, in.readAllBytes());
                }
                if (mode == FileMode.EXECUTABLE_FILE) {
                    executables.add(path);
                }
            }
        }
        return new FetchedRepo(commitId.getName(), files, executables);
    }

    private static boolean isSafePath(String path) {
        if (path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) {
            return false;
        }
        for (var segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
