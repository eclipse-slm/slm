package org.eclipse.slm.resource_management.common.ports;

import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface ICapabilitiesManager {

    List<UUID> getCapabilityServiceIdsOfResource(UUID resourceId) throws ResourceNotFoundException;

    boolean isResourceClusterMember(UUID resourceId) throws ResourceNotFoundException;

    /** The capability services of many resources at once; resources without any are missing in the result. */
    Map<UUID, List<UUID>> getCapabilityServiceIdsOfResources(Collection<UUID> resourceIds);

    /** The resources among the given ones that belong to a cluster. */
    Set<UUID> getClusterMembers(Collection<UUID> resourceIds);

}
