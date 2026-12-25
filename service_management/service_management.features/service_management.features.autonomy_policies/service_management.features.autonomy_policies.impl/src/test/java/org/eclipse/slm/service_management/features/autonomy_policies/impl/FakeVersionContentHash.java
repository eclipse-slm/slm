package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Service offering versions known to the tests, with the hash of their content. */
class FakeVersionContentHash implements VersionContentHash {

    final Map<UUID, String> hashes = new HashMap<>();

    @Override
    public Optional<String> hashOf(UUID serviceOfferingId, UUID serviceOfferingVersionId) {
        return hashOf(serviceOfferingVersionId);
    }

    @Override
    public Optional<String> hashOf(UUID serviceOfferingVersionId) {
        return Optional.ofNullable(hashes.get(serviceOfferingVersionId));
    }
}
