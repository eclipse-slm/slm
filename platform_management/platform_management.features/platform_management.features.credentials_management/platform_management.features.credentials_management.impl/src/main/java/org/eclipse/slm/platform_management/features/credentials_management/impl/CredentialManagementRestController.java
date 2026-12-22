package org.eclipse.slm.platform_management.features.credentials_management.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.credentials.CredentialsManager;
import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.credentials.exceptions.CredentialPermissionDeniedException;
import org.eclipse.slm.common.credentials.model.CredentialData;
import org.eclipse.slm.common.credentials.model.CredentialEntityLinkCreateDTO;
import org.eclipse.slm.common.credentials.model.CredentialReadDTO;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.platform_management.features.credentials_management.api.CredentialCreateRequest;
import org.eclipse.slm.platform_management.features.credentials_management.api.CredentialManagementRestApi;
import org.eclipse.slm.platform_management.features.credentials_management.api.CredentialManagementRestApiConfig;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(CredentialManagementRestApiConfig.BASE_PATH)
@Tag(name = CredentialManagementRestApiConfig.TAG)
public class CredentialManagementRestController implements CredentialManagementRestApi {

    /** Claim that Keycloak puts into service account tokens, but not into tokens of users. */
    private static final String CLAIM_CLIENT_ID = "client_id";

    private final CredentialsManager credentialsManager;

    public CredentialManagementRestController(CredentialsManager credentialsManager) {
        this.credentialsManager = credentialsManager;
    }

    @Override
    public ResponseEntity<CredentialReadDTO> getCredentialById(UUID credentialId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var credential = this.credentialsManager.getCredentialByIdForUser(credentialId, userAccessToken);
        return ResponseEntity.ok(credential);
    }

    @Override
    @PreAuthorize("authentication.tokenAttributes['client_id'] == 'resource_management'")
    public ResponseEntity<CredentialData> getCredentialDataById(UUID credentialId, String impersonatedGroupId) {
        var credentialData = this.credentialsManager.getCredentialDataById(credentialId, impersonatedGroupId);
        return ResponseEntity.ok(credentialData);
    }

    @Override
    public ResponseEntity<Void> createCredential(CredentialCreateRequest credentialCreateRequest) {
        this.checkOwnerGroup(credentialCreateRequest.getFullPathOwnerGroupId());
        credentialCreateRequest.getCredential().setId(UUID.randomUUID());
        this.storeCredential(credentialCreateRequest);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> createOrUpdateCredential(UUID credentialId, CredentialCreateRequest credentialCreateRequest) {
        var trustedCaller = this.checkOwnerGroup(credentialCreateRequest.getFullPathOwnerGroupId());
        if (!trustedCaller) {
            this.checkExistingCredentialBelongsToOwnerGroup(credentialId, credentialCreateRequest.getFullPathOwnerGroupId());
        }
        credentialCreateRequest.getCredential().setId(credentialId);
        this.storeCredential(credentialCreateRequest);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> deleteCredential(UUID credentialId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.credentialsManager.deleteCredentialForUser(credentialId, userAccessToken);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<List<CredentialReadDTO>> getCredentialsOfEntity(String entityId, String entityType) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var credentials = this.credentialsManager.getCredentialsOfEntityForUser(entityId, entityType, userAccessToken);
        return ResponseEntity.ok(credentials);
    }

    @Override
    public ResponseEntity<List<CredentialReadDTO>> getCredentialsOfUser() {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        if (jwtAuthenticationToken.getToken().getClaims().get("groups") instanceof List<?> groupsClaimList) {
            @SuppressWarnings("unchecked")
            var userGroups = (List<String>) groupsClaimList;
            var credentials = this.credentialsManager.getAllCredentialsForUser(userGroups, userAccessToken);
            return ResponseEntity.ok(credentials);
        }

        throw new IllegalStateException("User groups claim is missing or invalid in the JWT token");
    }

    @Override
    public ResponseEntity<Void> linkCredentialToEntity(UUID credentialId, CredentialEntityLinkCreateDTO entityLink) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.credentialsManager.getCredentialByIdForUser(credentialId, userAccessToken);
        this.credentialsManager.linkCredentialToEntity(credentialId, entityLink);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> deleteCredentialEntityLink(UUID credentialId, String entityType, String entityId, boolean deleteIfOrphaned) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.credentialsManager.getCredentialByIdForUser(credentialId, userAccessToken);
        this.credentialsManager.deleteCredentialEntityLink(credentialId, entityType, entityId, deleteIfOrphaned);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> addCredentialScopes(UUID credentialId, List<String> scopes) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.credentialsManager.getCredentialByIdForUser(credentialId, userAccessToken);
        this.credentialsManager.addCredentialScopes(credentialId, scopes);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> removeCredentialScopes(UUID credentialId, List<String> scopes) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.credentialsManager.getCredentialByIdForUser(credentialId, userAccessToken);
        this.credentialsManager.removeCredentialScopes(credentialId, scopes);
        return ResponseEntity.ok().build();
    }

    private void storeCredential(CredentialCreateRequest request) {
        try {
            this.credentialsManager.createCredential(request.getCredential(), request.getEntityLinks(),
                    request.getFullPathOwnerGroupId());
        } catch (VaultGroupNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Owner group '" + request.getFullPathOwnerGroupId() + "' has no Vault group", e);
        }
    }

    /**
     * The members of the owner group can read the credential, so a user may only assign one of their own groups.
     * Admins and the internal backend services (service account with client_id claim and a group below /backendServices)
     * may assign any group; other service accounts are treated like users.
     *
     * @return true if the caller is an admin or a backend service
     */
    private boolean checkOwnerGroup(String fullPathOwnerGroupId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        if (KeycloakTokenUtil.isAdmin(jwtAuthenticationToken)
                || (jwtAuthenticationToken.getToken().hasClaim(CLAIM_CLIENT_ID)
                    && KeycloakTokenUtil.getGroups(jwtAuthenticationToken).stream()
                            .anyMatch(g -> g.startsWith("/backendServices/")))) {
            return true;
        }
        if (fullPathOwnerGroupId == null || fullPathOwnerGroupId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Owner group (fullPathOwnerGroupId) must not be empty");
        }
        if (!KeycloakTokenUtil.getGroups(jwtAuthenticationToken).contains(fullPathOwnerGroupId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Owner group '" + fullPathOwnerGroupId + "' is not one of the caller's groups");
        }
        return false;
    }

    /**
     * createOrUpdate stores with the Vault admin client: without this check, any user could overwrite the credential
     * of another group by its id. A new id is fine; an existing credential must belong to the owner group.
     */
    private void checkExistingCredentialBelongsToOwnerGroup(UUID credentialId, String fullPathOwnerGroupId) {
        try {
            this.credentialsManager.getCredentialDataById(credentialId, fullPathOwnerGroupId);
        } catch (CredentialNotFoundException e) {
            // New credential
        } catch (CredentialPermissionDeniedException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Credential '" + credentialId + "' exists and does not belong to group '" + fullPathOwnerGroupId + "'");
        }
    }
}
