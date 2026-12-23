package org.eclipse.slm.resource_management.common.resources;

import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ResourcesRestApi {

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get all resources")
    ResponseEntity<List<ResourceDTO>> getResources() throws ResourceNotFoundException;

    /**
     * Access check for services that serve submodels of resources themselves (e.g. prometheus-aas): which of the given
     * resources may the caller (its token is passed through) read? Service accounts with the realm role
     * {@code slm-resource-reader} may read every existing resource. Ids of clusters are answered as well.
     */
    @RequestMapping(value = "/access-checks", method = RequestMethod.POST)
    @Operation(summary = "Check which of the given resources the caller may read")
    ResponseEntity<ResourceAccessCheckResponse> checkResourceAccess(
            @RequestBody ResourceAccessCheckRequest request
    );

    /**
     * As {@link #checkResourceAccess}, but also tells whether the caller may change the resource and which address it
     * has now: for services that connect to resources on their own (e.g. to collect data) and have to notice a changed
     * address. Unknown and not permitted ids are both missing.
     */
    @RequestMapping(value = "/access-checks/details", method = RequestMethod.POST)
    @Operation(summary = "Access of the caller to the given resources and their current addresses")
    ResponseEntity<List<ResourceAccessDetails>> getResourceAccessDetails(
            @RequestBody ResourceAccessCheckRequest request
    );

    /**
     * Access check of a service of the SLM for a user whose token it does not have, because a job of the user waited:
     * on which of the given resources, clusters and capability services may the user run jobs now?
     */
    @RequestMapping(value = "/access-checks/users/{userId}", method = RequestMethod.POST)
    @Operation(summary = "Check on which of the given resources a user may run jobs (services of the SLM and administrators only)")
    ResponseEntity<Set<UUID>> checkResourceAccessOfUser(
            @PathVariable(name = "userId") String userId,
            @RequestBody ResourceAccessCheckRequest request
    );

    @RequestMapping(value = "/{resourceId}", method = RequestMethod.GET)
    @Operation(summary = "Get resource")
    ResponseEntity<ResourceDTO> getResource(
            @PathVariable(name = "resourceId") UUID resourceId
    ) throws ResourceNotFoundException;

    @RequestMapping(value = "", method = RequestMethod.POST)
    @Operation(summary = "Add existing resource")
    ResponseEntity<UUID> addExistingResource(
            @RequestBody CreateResourceRequest createResourceRequest
    ) throws ResourceNotFoundException, ResourceDefinitionException;

    @RequestMapping(value = "/{resourceId}", method = RequestMethod.PUT)
    @Operation(summary = "Add existing resource with id")
    ResponseEntity<Void> addExistingResourceWithId(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestBody CreateResourceRequest createResourceRequest
    ) throws ResourceNotFoundException, ResourceDefinitionException;

    @RequestMapping(value = "/{resourceId}", method = RequestMethod.DELETE)
    @Operation(summary = "Delete resource")
    ResponseEntity<Void> deleteResource(
            @PathVariable(name = "resourceId") UUID resourceId
    );

    @RequestMapping(value = "/{resourceId}/location", method = RequestMethod.PUT)
    @Operation(summary = "Set location of resource with id")
    ResponseEntity<Void> setLocationOfResource(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "locationId", required = false) UUID locationId
    );

    @RequestMapping(value = "/{resourceId}/connection-parameters", method = RequestMethod.PUT)
    @Operation(summary = "Set connection parameters of resource with id")
    ResponseEntity<Void> setConnectionParametersOfResource(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "connectionParameters", required = false) String connectionParameters
    );

    @RequestMapping(value = "/{resourceId}", method = RequestMethod.PATCH)
    @Operation(summary = "Update selected properties of resource")
    ResponseEntity<Void> updateResource(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestBody ResourceUpdateRequest resourceUpdateRequest
    );

    /**
     * Unfiltered: returns the resource's owner groups regardless of the caller's own access rights. Intended
     * for service-to-service callers (e.g. notification_service) authenticated via their own Keycloak service
     * account, not for end users.
     */
    @RequestMapping(value = "/{resourceId}/owner-groups", method = RequestMethod.GET)
    @Operation(summary = "Get owner groups of resource")
    ResponseEntity<Set<String>> getOwnerGroupsOfResource(
            @PathVariable(name = "resourceId") UUID resourceId
    );
}
