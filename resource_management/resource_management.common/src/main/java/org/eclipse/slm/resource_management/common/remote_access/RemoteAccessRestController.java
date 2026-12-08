package org.eclipse.slm.resource_management.common.remote_access;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.access.OwnerGroupCheck;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(RemoteAccessRestApiConfig.BASE_PATH)
@Tag(name = RemoteAccessRestApiConfig.TAG)
public class RemoteAccessRestController implements RemoteAccessRestApi {

    private final static Logger LOG = LoggerFactory.getLogger(RemoteAccessRestController.class);

    private final RemoteAccessManager remoteAccessManager;

    private final AccessControlService accessControlService;

    @Autowired
    public RemoteAccessRestController(RemoteAccessManager remoteAccessManager, AccessControlService accessControlService) {
        this.remoteAccessManager = remoteAccessManager;
        this.accessControlService = accessControlService;
    }

    /** Remote accesses are only added to resources the caller has access to. */
    private void checkResourceAccess(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        if (!this.accessControlService.hasAccess(
                AccessControlObjectType.RESOURCE, resourceId, UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    /**
     * Reading and deleting need access to the remote access itself: deleting does not depend on the credential being
     * readable (see RemoteAccessManagerImpl#deleteRemoteAccessById), so without this any user could delete it by id.
     */
    private void checkRemoteAccessAccess(UUID resourceId, UUID remoteAccessId, JwtAuthenticationToken jwtAuthenticationToken) {
        if (!this.accessControlService.hasAccess(
                AccessControlObjectType.REMOTE_ACCESS, remoteAccessId, UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new RemoteAccessNotFoundException(remoteAccessId, resourceId);
        }
    }

    @Override
    public ResponseEntity<RemoteAccessDTOReadFull> getRemoteAccessOfResourceById(
            UUID resourceId,
            UUID remoteAccessId) {

        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkRemoteAccessAccess(resourceId, remoteAccessId, jwtAuthenticationToken);
        var accessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);

        var remoteAccessDto = remoteAccessManager.getRemoteAccessByIdOrThrow(resourceId, remoteAccessId, accessToken);

        return ResponseEntity.ok(remoteAccessDto);
    }

    @Override
    public ResponseEntity<RemoteAccessDTOReadFull> addRemoteAccessForResource(
        UUID resourceId,
        RemoteAccessCreateDTO remoteAccessCreateDTO) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        OwnerGroupCheck.checkOwnerGroup(jwtAuthenticationToken, remoteAccessCreateDTO.getFullPathOwnerGroupId());
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);

        var remoteAccessDto = this.remoteAccessManager.addRemoteAccessForResource(resourceId, remoteAccessCreateDTO, userAccessToken);

        return ResponseEntity.ok(remoteAccessDto);
    }

    @Override
    public ResponseEntity<Void> deleteRemoteAccessOfResourceById(
            UUID resourceId,
            UUID remoteAccessId,
            boolean deleteCredentialIfOrphaned) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkRemoteAccessAccess(resourceId, remoteAccessId, jwtAuthenticationToken);
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        remoteAccessManager.deleteRemoteAccessById(resourceId, remoteAccessId, userAccessToken, deleteCredentialIfOrphaned);

        return ResponseEntity.ok().build();
    }

    @Override
    public List<ConnectionTypeDTO> getRemoteConnectionTypes() {
        var connectionTypeDTOs = new ArrayList<ConnectionTypeDTO>();
        Arrays.stream(ConnectionType.values())
            .filter(ct -> ct.getRemoteAccess())
            .forEach(t -> connectionTypeDTOs.add(new ConnectionTypeDTO(t)));

        return connectionTypeDTOs;
    }
}
