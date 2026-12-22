package org.eclipse.slm.platform_management.features.user_management.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.List;

public interface UserGroupsRestApi {

    @RequestMapping(value = "", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the shared user groups (/userGroups/<name>) with their members")
    ResponseEntity<List<UserGroup>> getUserGroups();

    @RequestMapping(value = "", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create a shared user group that can own objects (idempotent: an existing group gets its Vault group and alias)")
    ResponseEntity<UserGroup> createUserGroup(@RequestBody UserGroupCreateRequest userGroupCreateRequest);

    @RequestMapping(value = "{name}", method = RequestMethod.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Delete a shared user group; rejected with 409 as long as it owns objects")
    ResponseEntity<Void> deleteUserGroup(@PathVariable(name = "name") String name);

    @RequestMapping(value = "{name}/members/{username}", method = RequestMethod.PUT, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Add a user (or the service account of an agent, service-account-<client>) to a shared user group")
    ResponseEntity<Void> addUserGroupMember(@PathVariable(name = "name") String name,
                                            @PathVariable(name = "username") String username);

    @RequestMapping(value = "{name}/members/{username}", method = RequestMethod.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Remove a user from a shared user group")
    ResponseEntity<Void> removeUserGroupMember(@PathVariable(name = "name") String name,
                                               @PathVariable(name = "username") String username);
}
