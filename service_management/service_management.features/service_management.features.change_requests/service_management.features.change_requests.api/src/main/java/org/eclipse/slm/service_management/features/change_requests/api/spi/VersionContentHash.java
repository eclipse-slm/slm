package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * Hash over the content of a service offering version (deployment definition including file hashes, option
 * definitions). Empty if not known; the change request then binds the approval to the version id only.
 */
public interface VersionContentHash {

    Optional<String> hashOf(UUID serviceOfferingId, UUID serviceOfferingVersionId);
}
