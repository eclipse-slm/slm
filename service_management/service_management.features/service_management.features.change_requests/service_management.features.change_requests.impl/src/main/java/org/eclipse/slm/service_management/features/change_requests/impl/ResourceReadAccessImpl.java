package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ResourceReadAccess;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The access check of the change requests ({@link ResourceAccess}) for other features. */
@Component
class ResourceReadAccessImpl implements ResourceReadAccess {

    private final ResourceAccess resourceAccess;

    ResourceReadAccessImpl(ResourceAccess resourceAccess) {
        this.resourceAccess = resourceAccess;
    }

    @Override
    public Set<UUID> readable(Collection<UUID> resourceIds, Authentication caller) {
        return this.resourceAccess.readable(Caller.of(caller), resourceIds);
    }
}
