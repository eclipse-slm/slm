package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * Hash over the content of a service offering version (deployment definition including file hashes, option
 * definitions). Empty if not known; the change request then binds the approval to the version id only.
 */
public interface VersionContentHash {

    Optional<String> hashOf(UUID serviceOfferingId, UUID serviceOfferingVersionId);

    /** Hash of the version with this id, whatever offering it belongs to; empty if the version is unknown. */
    default Optional<String> hashOf(UUID serviceOfferingVersionId) {
        return Optional.empty();
    }

    /**
     * The hashed content of the version as readable text (indented canonical JSON), from which the diff of a change
     * request is built; empty if the version is unknown.
     */
    default Optional<String> contentOf(UUID serviceOfferingId, UUID serviceOfferingVersionId) {
        return Optional.empty();
    }
}
