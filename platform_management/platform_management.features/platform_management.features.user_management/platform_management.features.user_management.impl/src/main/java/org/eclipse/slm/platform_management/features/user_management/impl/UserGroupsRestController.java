package org.eclipse.slm.platform_management.features.user_management.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdminOrApiKey;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroup;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupCreateRequest;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupsRestApi;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupsRestApiConfig;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping(UserGroupsRestApiConfig.BASE_PATH)
@Tag(name = UserGroupsRestApiConfig.TAG)
public class UserGroupsRestController implements UserGroupsRestApi {

    private final UserGroupManager userGroupManager;

    public UserGroupsRestController(UserGroupManager userGroupManager) {
        this.userGroupManager = userGroupManager;
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<List<UserGroup>> getUserGroups() {
        return ResponseEntity.ok(this.userGroupManager.getUserGroups());
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<UserGroup> createUserGroup(@Valid @RequestBody UserGroupCreateRequest userGroupCreateRequest) {
        return ResponseEntity.ok(this.userGroupManager.createUserGroup(userGroupCreateRequest));
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> deleteUserGroup(String name) {
        this.userGroupManager.deleteUserGroup(name);
        return ResponseEntity.noContent().build();
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> addUserGroupMember(String name, String username) {
        this.userGroupManager.addMember(name, username);
        return ResponseEntity.noContent().build();
    }

    @Override
    @AuthorizedAsSlmAdminOrApiKey
    public ResponseEntity<Void> removeUserGroupMember(String name, String username) {
        this.userGroupManager.removeMember(name, username);
        return ResponseEntity.noContent().build();
    }

    /** Invalid group name in the path (the request body is validated by @Valid). */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
    }
}
