package org.eclipse.slm.resource_management.common.jobguard;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Asks the service management whether a resource is under change control. */
public interface ChangeControlClient {

    /**
     * @return whether the resource is under change control
     * @throws RuntimeException if the service management cannot answer
     */
    boolean isUnderChangeControl(UUID resourceId);

    /**
     * @return those of the resources that are under change control
     * @throws RuntimeException if the service management cannot answer
     */
    Set<UUID> underChangeControl(Collection<UUID> resourceIds);
}
