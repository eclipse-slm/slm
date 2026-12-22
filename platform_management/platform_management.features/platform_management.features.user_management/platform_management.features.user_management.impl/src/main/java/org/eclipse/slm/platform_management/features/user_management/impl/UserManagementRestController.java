package org.eclipse.slm.platform_management.features.user_management.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdminOrApiKey;
import org.eclipse.slm.platform_management.features.user_management.api.UserCreateRequest;
import org.eclipse.slm.platform_management.features.user_management.api.UserManagementRestApi;
import org.eclipse.slm.platform_management.features.user_management.api.UserManagementRestApiConfig;
import org.eclipse.slm.platform_management.features.user_management.api.UserRolesUpdateRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping(UserManagementRestApiConfig.BASE_PATH)
@Tag(name = UserManagementRestApiConfig.TAG)
public class UserManagementRestController implements UserManagementRestApi {

    private final UserManager userManager;

    public UserManagementRestController(UserManager userManager) {
        this.userManager = userManager;
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<List<Map<String, Object>>> getUsers() {
        return ResponseEntity.ok(this.userManager.getUsers());
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> createUser(@Valid @RequestBody UserCreateRequest userCreateRequest) {
        this.userManager.createUser(userCreateRequest);
        return ResponseEntity.ok().build();
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> makeUserAdmin(String username) {
        this.userManager.makeUserAdmin(username);
        return ResponseEntity.ok().build();
    }

    @Override
    @AuthorizedAsSlmAdmin
    public ResponseEntity<Set<String>> getAssignableRoles() {
        return ResponseEntity.ok(this.userManager.getAssignableRoles());
    }

    @Override
    @AuthorizedAsSlmAdmin
    public ResponseEntity<Set<String>> getUserRoles(String username) {
        return ResponseEntity.ok(this.userManager.getUserRoles(username));
    }

    @Override
    @AuthorizedAsSlmAdmin
    public ResponseEntity<Set<String>> setUserRoles(String username, UserRolesUpdateRequest userRolesUpdateRequest) {
        return ResponseEntity.ok(this.userManager.setUserRoles(username, userRolesUpdateRequest.getRoles(),
                requireAdminPerson()));
    }

    /**
     * Only persons change roles: not an API key, a service account, an agent or a device, nor an agent client that acts
     * with the token of an administrator.
     */
    private static String requireAdminPerson() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt
                && SlmOperatorAccess.isAdmin(jwt)
                && SlmOperatorAccess.decide(jwt) != SlmOperatorAccess.Decision.AGENT_OR_DEVICE) {
            var username = jwt.getToken().getClaimAsString("preferred_username");
            if (username != null && !username.startsWith(UserManagerImpl.SERVICE_ACCOUNT_PREFIX)) {
                return username;
            }
        }
        throw new AccessDeniedException("Only administrators (persons) can change the roles of users");
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> deleteUser(String username) {
        this.userManager.deleteUser(username);
        return ResponseEntity.ok().build();
    }
}

