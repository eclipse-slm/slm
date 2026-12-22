package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.springframework.security.core.Authentication;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Which resources a caller may read, asked from the Resource Management. Fails closed. */
public interface ResourceReadAccess {

    /** The given resources the caller may read; empty if the access cannot be checked. */
    Set<UUID> readable(Collection<UUID> resourceIds, Authentication caller);
}
