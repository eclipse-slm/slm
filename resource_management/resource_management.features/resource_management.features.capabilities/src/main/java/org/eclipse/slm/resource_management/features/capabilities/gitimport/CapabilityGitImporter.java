package org.eclipse.slm.resource_management.features.capabilities.gitimport;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.common.gitimport.GitDefinitionFileReader;
import org.eclipse.slm.resource_management.features.capabilities.PlaybookContractValidator;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Reads a capability definition file from a git repository (see {@link GitDefinitionFileReader}: shallow clone into a
 * temporary directory, fixed top-level {@code id} required).
 *
 * <p>A capability definition in its own repository does not name the repository: every {@link AnsibleAction} without
 * {@code repo} or {@code ref} gets the imported repository URL and ref, and {@value #CAPABILITY_VERSION_PLACEHOLDER} in
 * an action {@code image} is replaced by the ref (capability images are tagged like the capability). The declared
 * playbook contract is checked with {@link PlaybookContractValidator} (HTTP 422 if rejected).
 */
@Service
public class CapabilityGitImporter {

    static final String DEFAULT_REF = GitDefinitionFileReader.DEFAULT_REF;
    static final String DEFAULT_FILE_PATH = "capability.json";
    public static final String CAPABILITY_VERSION_PLACEHOLDER = "${capability.version}";

    private final ObjectMapper objectMapper;
    private final GitDefinitionFileReader reader;

    // Package-private so tests can check that clones are cleaned up
    Path tempRoot = Paths.get(System.getProperty("java.io.tmpdir"));

    public CapabilityGitImporter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.reader = new GitDefinitionFileReader(objectMapper, "capability", CapabilityImportException::new);
    }

    public CapabilityDTOApi importCapability(CapabilityGitImportRequest request) {
        var repositoryUrl = reader.validateRepositoryUrl(request.repositoryUrl());
        return fetch(repositoryUrl, GitDefinitionFileReader.orDefault(request.branch(), DEFAULT_REF),
                GitDefinitionFileReader.orDefault(request.filePath(), DEFAULT_FILE_PATH));
    }

    // No scheme check here, so tests can read from local file:// repositories
    CapabilityDTOApi fetch(String repositoryUrl, String ref, String filePath) {
        var tree = reader.read(tempRoot, repositoryUrl, ref, filePath);
        CapabilityDTOApi capability;
        try {
            capability = objectMapper.treeToValue(tree, CapabilityDTOApi.class);
        } catch (JacksonException e) {
            throw new CapabilityImportException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' is not a valid capability definition: " + e.getMessage(), e);
        }
        if (capability == null) {
            throw new CapabilityImportException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "File '" + filePath + "' does not contain a capability definition");
        }
        applyRepositoryDefaults(capability, repositoryUrl, ref);
        PlaybookContractValidator.check(capability.getName(), capability.getPlaybookContract(),
                capability.getActions().values()).ifPresent(reason -> {
            throw new CapabilityImportException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
        });
        return capability;
    }

    /**
     * Sets {@code repo} and {@code ref} of Ansible actions that define none and resolves
     * {@value #CAPABILITY_VERSION_PLACEHOLDER} in their images. Explicit values are kept.
     */
    static void applyRepositoryDefaults(CapabilityDTOApi capability, String repositoryUrl, String ref) {
        if (capability.getActions() == null) {
            return;
        }
        for (var action : capability.getActions().values()) {
            if (!(action instanceof AnsibleAction ansibleAction)) {
                continue;
            }
            if (ansibleAction.getRepo() == null || ansibleAction.getRepo().isBlank()) {
                ansibleAction.setRepo(repositoryUrl);
            }
            if (ansibleAction.getRef() == null || ansibleAction.getRef().isBlank()) {
                ansibleAction.setRef(ref);
            }
            var image = ansibleAction.getImage();
            if (image != null && image.contains(CAPABILITY_VERSION_PLACEHOLDER)) {
                ansibleAction.setImage(image.replace(CAPABILITY_VERSION_PLACEHOLDER, ref));
            }
            ansibleAction.setImages(ansibleAction.getImages().stream()
                    .map(variant -> variant.replaceInImage(CAPABILITY_VERSION_PLACEHOLDER, ref))
                    .toList());
        }
    }
}
