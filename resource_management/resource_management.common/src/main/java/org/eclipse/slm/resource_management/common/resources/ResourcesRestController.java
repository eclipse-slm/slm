package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.slm.resource_management.common.aas.ResourceAccess;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.access.OwnerGroupCheck;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@RestController
@RequestMapping(ResourcesRestApiConfig.BASE_PATH)
@Tag(name = ResourcesRestApiConfig.TAG)
public class ResourcesRestController implements ResourcesRestApi {

    private final static Logger LOG = LoggerFactory.getLogger(ResourcesRestController.class);

    private final ResourcesManager resourcesManager;

    private final ResourceAccess resourceAccess;

    private final RequesterRights requesterRights;

    @Autowired
    public ResourcesRestController(ResourcesManager resourcesManager, ResourceAccess resourceAccess,
                                   RequesterRights requesterRights) {
        this.requesterRights = requesterRights;
        this.resourcesManager = resourcesManager;
        this.resourceAccess = resourceAccess;
    }

    private JwtAuthenticationToken currentJwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }

    private UserContext currentUserContext() {
        return UserContext.fromJwt(currentJwt());
    }

    @Override
    public ResponseEntity<ResourceAccessCheckResponse> checkResourceAccess(ResourceAccessCheckRequest request) {
        var ids = request == null || request.resourceIds() == null ? List.<UUID>of() : request.resourceIds();
        if (ids.size() > ResourceAccessCheckRequest.MAX_RESOURCE_IDS || ids.stream().anyMatch(java.util.Objects::isNull)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(new ResourceAccessCheckResponse(this.resourceAccess.readable(ids)));
    }

    @Override
    public ResponseEntity<List<ResourceAccessDetails>> getResourceAccessDetails(ResourceAccessCheckRequest request) {
        var ids = request == null || request.resourceIds() == null ? List.<UUID>of() : request.resourceIds();
        if (ids.size() > ResourceAccessCheckRequest.MAX_RESOURCE_IDS || ids.stream().anyMatch(Objects::isNull)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(this.resourceAccess.accessDetails(ids));
    }

    @Override
    public ResponseEntity<Set<UUID>> checkResourceAccessOfUser(String userId, ResourceAccessCheckRequest request) {
        var caller = currentUserContext();
        if (!caller.isAdmin() && !caller.isSystem()) {
            throw new AccessDeniedException("Only services of the SLM and administrators can check the access of others");
        }
        var ids = request == null || request.resourceIds() == null ? List.<UUID>of() : request.resourceIds();
        if (ids.size() > ResourceAccessCheckRequest.MAX_RESOURCE_IDS || ids.stream().anyMatch(Objects::isNull)) {
            return ResponseEntity.badRequest().build();
        }
        final Optional<UserContext> user;
        try {
            user = this.requesterRights.userOf(userId);
        } catch (RuntimeException e) {
            LOG.warn("Rights of user [id='{}'] could not be read from Keycloak ({})", userId, e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The rights of the user could not be checked");
        }
        return ResponseEntity.ok(user.<Set<UUID>>map(u ->
                new HashSet<>(this.requesterRights.accessible(ids, u, AccessMode.EXECUTE))).orElse(Set.of()));
    }

    @Override
    public ResponseEntity<List<ResourceDTO>> getResources() throws ResourceNotFoundException {
        var resources = this.resourcesManager.getResources(currentUserContext(), AccessMode.READ);
        var resourceDTOs = ResourceMapper.INSTANCE.toDto(resources);

        return ResponseEntity.ok(resourceDTOs);
    }

    @Override
    public ResponseEntity<ResourceDTO> getResource(UUID resourceId) throws ResourceNotFoundException {
        var resource = this.resourcesManager.getResourceById(resourceId, currentUserContext(), AccessMode.READ)
                .orElseThrow(() -> new ResourceNotFoundException(resourceId));
        var resourceDTO = ResourceMapper.INSTANCE.toDto(resource);

        return ResponseEntity.ok(resourceDTO);
    }

    @Override
    public ResponseEntity<UUID> addExistingResource(CreateResourceRequest createResourceRequest) throws ResourceNotFoundException, ResourceDefinitionException {
        OwnerGroupCheck.checkOwnerGroup(currentJwt(), createResourceRequest.getFullPathOwnerGroupId());
        UUID resourceId = UUID.randomUUID();
        this.resourcesManager.createResource(
                resourceId,
                null,
                createResourceRequest.getResourceHostname(),
                createResourceRequest.getResourceIp(),
                null,
                null,
                createResourceRequest.getDigitalNameplateV3(),
                createResourceRequest.getFullPathOwnerGroupId()
        );

        return new ResponseEntity<>(resourceId, HttpStatus.CREATED);
    }

    @Override
    public ResponseEntity<Void> addExistingResourceWithId(UUID resourceId, CreateResourceRequest createResourceRequest) throws ResourceNotFoundException, ResourceDefinitionException {
        OwnerGroupCheck.checkOwnerGroup(currentJwt(), createResourceRequest.getFullPathOwnerGroupId());
        this.resourcesManager.createResource(
                resourceId,
                null,
                createResourceRequest.getResourceHostname(),
                createResourceRequest.getResourceIp(),
                null,
                null,
                createResourceRequest.getDigitalNameplateV3(),
                createResourceRequest.getFullPathOwnerGroupId()
        );

        return new ResponseEntity(HttpStatus.CREATED);
    }

    @Override
    public ResponseEntity<Void> deleteResource(UUID resourceId) {
        this.resourcesManager.deleteResource(resourceId, currentUserContext());

        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> setLocationOfResource(UUID resourceId, UUID locationId) {
        this.resourcesManager.setLocationOfResource(resourceId, locationId, currentUserContext());

        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> setConnectionParametersOfResource(UUID resourceId, String connectionParameters) {
        this.resourcesManager.getResourceByIdOrThrow(resourceId, currentUserContext());
        this.resourcesManager.setConnectionParametersOfResource(resourceId, connectionParameters);

        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> updateResource(UUID resourceId, ResourceUpdateRequest updateResourceRequest) {
        this.resourcesManager.updateResource(resourceId, updateResourceRequest, currentUserContext());
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Set<String>> getOwnerGroupsOfResource(UUID resourceId) {
        // Backend services look up whom to notify, they have no access of their own to the resource
        if (!OwnerGroupCheck.isInternalBackendService(currentJwt())) {
            this.resourcesManager.getResourceById(resourceId, currentUserContext(), AccessMode.READ)
                    .orElseThrow(() -> new ResourceNotFoundException(resourceId));
        }
        var ownerGroups = this.resourcesManager.getOwnerGroupsOfResource(resourceId);
        return ResponseEntity.ok(ownerGroups);
    }
}
