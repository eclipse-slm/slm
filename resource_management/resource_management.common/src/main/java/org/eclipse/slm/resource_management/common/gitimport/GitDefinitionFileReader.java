package org.eclipse.slm.resource_management.common.gitimport;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.util.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reads a JSON definition file (capability or profiler definition) from a git repository via a shallow clone into a
 * temporary directory that is removed afterwards.
 *
 * <p>The file must contain a JSON object with a fixed top-level {@code id} (UUID), so that importing another ref of
 * the repository updates the existing entity instead of creating a duplicate. Errors are thrown as
 * {@link ResponseStatusException}s created by the given {@link ExceptionFactory} (400 invalid URL or path, 404 ref or
 * file not found, 422 invalid content, 502 repository not reachable).
 */
public class GitDefinitionFileReader {

    private static final Logger LOG = LoggerFactory.getLogger(GitDefinitionFileReader.class);

    public static final String DEFAULT_REF = "main";
    private static final int TIMEOUT_SECONDS = 30;
    private static final long MAX_FILE_SIZE_BYTES = 1024 * 1024;
    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");

    /** Creates the exception thrown for a failed import. */
    @FunctionalInterface
    public interface ExceptionFactory {
        ResponseStatusException create(HttpStatus status, String reason, Throwable cause);
    }

    private final ObjectMapper objectMapper;
    private final String kind;
    private final ExceptionFactory exceptionFactory;

    /**
     * @param kind name of the definition in messages, e.g. {@code capability} or {@code profiler}
     */
    public GitDefinitionFileReader(ObjectMapper objectMapper, String kind, ExceptionFactory exceptionFactory) {
        this.objectMapper = objectMapper;
        this.kind = kind;
        this.exceptionFactory = exceptionFactory;
    }

    /**
     * Checks that the URL is an http(s) URL with a host and returns it trimmed.
     */
    public String validateRepositoryUrl(String repositoryUrl) {
        var url = repositoryUrl == null ? "" : repositoryUrl.trim();
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw fail(HttpStatus.BAD_REQUEST, "Invalid repository URL '" + url + "'", null);
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!ALLOWED_SCHEMES.contains(scheme) || uri.getHost() == null || uri.getHost().isBlank()) {
            throw fail(HttpStatus.BAD_REQUEST, "Repository URL must start with http:// or https:// and contain a host", null);
        }
        return url;
    }

    /**
     * Clones {@code ref} (branch or tag) of the repository and reads {@code filePath}. Does not check the URL scheme
     * (see {@link #validateRepositoryUrl(String)}), so that tests can read from local file:// repositories.
     *
     * @param tempRoot directory in which the temporary clone is created
     * @return the JSON object of the file; it contains a valid top-level {@code id}
     */
    public JsonNode read(Path tempRoot, String repositoryUrl, String ref, String filePath) {
        var relativePath = validateRelativePath(filePath);
        var fullRef = resolveRef(repositoryUrl, ref);

        Path cloneDir;
        try {
            cloneDir = Files.createTempDirectory(tempRoot, kind + "-import-");
        } catch (IOException e) {
            throw fail(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to create clone directory", e);
        }

        try {
            try (Git ignored = Git.cloneRepository()
                    .setURI(repositoryUrl)
                    .setDirectory(cloneDir.toFile())
                    .setBranch(fullRef)
                    .setBranchesToClone(List.of(fullRef))
                    .setDepth(1)
                    .setTimeout(TIMEOUT_SECONDS)
                    .call()) {
                // only the working tree is needed
            } catch (GitAPIException e) {
                throw fail(HttpStatus.BAD_GATEWAY, "Failed to clone repository '" + repositoryUrl + "': " + e.getMessage(), e);
            }
            return readDefinition(cloneDir, relativePath, filePath);
        } finally {
            deleteRecursively(cloneDir);
        }
    }

    private Path validateRelativePath(String filePath) {
        Path path;
        try {
            path = Paths.get(filePath).normalize();
        } catch (InvalidPathException e) {
            throw fail(HttpStatus.BAD_REQUEST, "Invalid file path '" + filePath + "'", null);
        }
        if (path.isAbsolute() || path.toString().isEmpty() || path.startsWith("..")) {
            throw fail(HttpStatus.BAD_REQUEST, "File path '" + filePath + "' must be relative to the repository root", null);
        }
        return path;
    }

    private String resolveRef(String repositoryUrl, String ref) {
        Collection<Ref> remoteRefs;
        try {
            remoteRefs = Git.lsRemoteRepository()
                    .setRemote(repositoryUrl)
                    .setHeads(true)
                    .setTags(true)
                    .setTimeout(TIMEOUT_SECONDS)
                    .call();
        } catch (GitAPIException e) {
            throw fail(HttpStatus.BAD_GATEWAY, "Failed to access repository '" + repositoryUrl + "': " + e.getMessage(), e);
        }
        for (var candidate : List.of(Constants.R_HEADS + ref, Constants.R_TAGS + ref)) {
            if (remoteRefs.stream().anyMatch(r -> r.getName().equals(candidate))) {
                return candidate;
            }
        }
        throw fail(HttpStatus.NOT_FOUND, "Branch or tag '" + ref + "' not found", null);
    }

    private JsonNode readDefinition(Path cloneDir, Path relativePath, String filePath) {
        var file = cloneDir.resolve(relativePath);
        if (!Files.exists(file)) {
            throw fail(HttpStatus.NOT_FOUND, "File '" + filePath + "' not found", null);
        }
        Path realFile;
        try {
            realFile = file.toRealPath();
            if (!realFile.startsWith(cloneDir.toRealPath())) {
                throw fail(HttpStatus.BAD_REQUEST, "File path '" + filePath + "' points outside the repository", null);
            }
        } catch (IOException e) {
            throw fail(HttpStatus.NOT_FOUND, "File '" + filePath + "' not found", e);
        }
        if (!Files.isRegularFile(realFile)) {
            throw fail(HttpStatus.NOT_FOUND, "File '" + filePath + "' not found", null);
        }

        JsonNode tree;
        try {
            if (Files.size(realFile) > MAX_FILE_SIZE_BYTES) {
                throw fail(HttpStatus.UNPROCESSABLE_CONTENT,
                        "File '" + filePath + "' is larger than " + MAX_FILE_SIZE_BYTES / 1024 + " KiB", null);
            }
            tree = objectMapper.readTree(Files.readAllBytes(realFile));
        } catch (IOException | JacksonException e) {
            throw fail(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' is not a valid " + kind + " definition: " + e.getMessage(), e);
        }
        if (tree == null || !tree.isObject()) {
            throw fail(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' does not contain a " + kind + " definition", null);
        }
        requireId(tree, filePath);
        return tree;
    }

    /**
     * An imported definition must carry a fixed id, so that importing it again (e.g. a new tag) updates the existing
     * entity instead of creating a duplicate. Without it the DTO would get a random id.
     */
    private void requireId(JsonNode tree, String filePath) {
        var id = tree.get("id");
        if (id == null || !id.isString() || id.asString().isBlank()) {
            throw fail(HttpStatus.UNPROCESSABLE_CONTENT, "File '" + filePath
                    + "' declares no " + kind + " id; a " + kind + " definition must contain a fixed top-level \"id\" (UUID)"
                    + " so that a re-import updates the existing " + kind, null);
        }
        try {
            UUID.fromString(id.asString().trim());
        } catch (IllegalArgumentException e) {
            throw fail(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' declares an invalid " + kind + " id (expected a UUID)", null);
        }
    }

    /** Creates the exception for {@code status} and {@code reason}. */
    public ResponseStatusException fail(HttpStatus status, String reason, Throwable cause) {
        return exceptionFactory.create(status, reason, cause);
    }

    private static void deleteRecursively(Path dir) {
        try {
            FileUtils.delete(dir.toFile(), FileUtils.RECURSIVE | FileUtils.RETRY | FileUtils.SKIP_MISSING);
        } catch (IOException e) {
            LOG.warn("Failed to delete clone directory '{}'", dir, e);
        }
    }

    /** {@code value} trimmed, or {@code defaultValue} if it is null or blank. */
    public static String orDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }
}
