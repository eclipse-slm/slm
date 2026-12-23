package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceRuntimeException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ResourcesManager {

    List<BasicResource> getResources(UserContext userContext) throws ResourceNotFoundException, ResourceRuntimeException;

    /** Resources the user has access to in the given mode, see {@link #getResourceById(UUID, UserContext, AccessMode)}. */
    List<BasicResource> getResources(UserContext userContext, AccessMode mode) throws ResourceNotFoundException, ResourceRuntimeException;

    Optional<BasicResource> getResourceById(UUID resourceId, UserContext userContext) throws ResourceRuntimeException;

    BasicResource getResourceByIdOrThrow(UUID resourceId, UserContext userContext) throws ResourceRuntimeException, ResourceNotFoundException;

    /**
     * Resource in the given access mode. The variants without a mode mean {@link AccessMode#WRITE}: only
     * {@link AccessMode#READ} and {@link AccessMode#EXECUTE} are open to the system role, e.g. for jobs without
     * user token.
     */
    Optional<BasicResource> getResourceById(UUID resourceId, UserContext userContext, AccessMode mode) throws ResourceRuntimeException;

    BasicResource createResource(
            UUID resourceId,
            String assetId,
            String resourceHostname,
            String resourceIp,
            String firmwareVersion,
            String driverId,
            DigitalNameplateV3 digitalNameplateV3,
            String fullPathOwnerGroupId
    ) throws ResourceNotFoundException, ResourceRuntimeException, ResourceDefinitionException;

    void deleteResource(UUID resourceId, UserContext userContext) throws ResourceNotFoundException, ResourceRuntimeException;

    void setLocationOfResource(UUID resourceId, UUID locationId, UserContext userContext);

    String getConnectionParametersOfResource(UUID resourceId);

    void setConnectionParametersOfResource(UUID resourceId, String connectionParameters);

    void setFirmwareVersionOfResource(UUID resourceId, String firmwareVersion);

    void updateResource(UUID resourceId, ResourceUpdateRequest updateResourceRequest, UserContext userContext)
            throws ResourceNotFoundException, ResourceRuntimeException;

    /**
     * Unfiltered lookup for service-to-service callers (e.g. notification_service) that need to resolve a
     * resource's owner groups without holding a user's own access rights to that resource.
     */
    Set<String> getOwnerGroupsOfResource(UUID resourceId);
}
