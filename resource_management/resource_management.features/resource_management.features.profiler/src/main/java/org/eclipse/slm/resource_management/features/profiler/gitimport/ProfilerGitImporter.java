package org.eclipse.slm.resource_management.features.profiler.gitimport;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.common.gitimport.GitDefinitionFileReader;
import org.eclipse.slm.resource_management.features.profiler.AnsibleAction;
import org.eclipse.slm.resource_management.features.profiler.ProfilerDTOApi;
import org.eclipse.slm.resource_management.features.profiler.ProfilerPlaybookContract;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Reads a profiler definition file ({@code profiler.json}) from a git repository, analogous to the git import of
 * capabilities (see {@link GitDefinitionFileReader}: shallow clone into a temporary directory, fixed top-level
 * {@code id} required).
 *
 * <p>A profiler definition in its own repository does not name the repository: an {@link AnsibleAction} without
 * {@code repo} or {@code ref} gets the imported repository URL and ref, and {@value #PROFILER_VERSION_PLACEHOLDER} in
 * its {@code image} is replaced by the ref (profiler images are tagged like the profiler). The definition must contain
 * an action, and the declared playbook contract is checked with {@link ProfilerPlaybookContract} (HTTP 422 otherwise).
 */
@Service
public class ProfilerGitImporter {

    static final String DEFAULT_FILE_PATH = "profiler.json";
    public static final String PROFILER_VERSION_PLACEHOLDER = "${profiler.version}";

    private final ObjectMapper objectMapper;
    private final GitDefinitionFileReader reader;

    // Package-private so tests can check that clones are cleaned up
    Path tempRoot = Paths.get(System.getProperty("java.io.tmpdir"));

    public ProfilerGitImporter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.reader = new GitDefinitionFileReader(objectMapper, "profiler", ProfilerImportException::new);
    }

    public ProfilerDTOApi importProfiler(ProfilerGitImportRequest request) {
        var repositoryUrl = reader.validateRepositoryUrl(request.repositoryUrl());
        return fetch(repositoryUrl, GitDefinitionFileReader.orDefault(request.branch(), GitDefinitionFileReader.DEFAULT_REF),
                GitDefinitionFileReader.orDefault(request.filePath(), DEFAULT_FILE_PATH));
    }

    // No scheme check here, so tests can read from local file:// repositories
    ProfilerDTOApi fetch(String repositoryUrl, String ref, String filePath) {
        var tree = reader.read(tempRoot, repositoryUrl, ref, filePath);
        ProfilerDTOApi profiler;
        try {
            profiler = objectMapper.treeToValue(tree, ProfilerDTOApi.class);
        } catch (JacksonException e) {
            throw new ProfilerImportException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' is not a valid profiler definition: " + e.getMessage(), e);
        }
        if (profiler == null || profiler.getAction() == null) {
            throw new ProfilerImportException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' does not contain a profiler definition with an action");
        }
        applyRepositoryDefaults(profiler, repositoryUrl, ref);
        ProfilerPlaybookContract.check(profiler.getName(), profiler.getPlaybookContract(), profiler.getAction())
                .ifPresent(reason -> {
                    throw new ProfilerImportException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
                });
        return profiler;
    }

    /**
     * Sets {@code repo} and {@code ref} of the Ansible action if it defines none and resolves
     * {@value #PROFILER_VERSION_PLACEHOLDER} in its image. Explicit values are kept.
     */
    static void applyRepositoryDefaults(ProfilerDTOApi profiler, String repositoryUrl, String ref) {
        if (!(profiler.getAction() instanceof AnsibleAction action)) {
            return;
        }
        if (action.getRepo().isBlank()) {
            action.setRepo(repositoryUrl);
        }
        if (action.getRef().isBlank()) {
            action.setRef(ref);
        }
        var image = action.getImage();
        if (image != null && image.contains(PROFILER_VERSION_PLACEHOLDER)) {
            action.setImage(image.replace(PROFILER_VERSION_PLACEHOLDER, ref));
        }
        action.setImages(action.getImages().stream()
                .map(variant -> variant.replaceInImage(PROFILER_VERSION_PLACEHOLDER, ref))
                .toList());
    }
}
