package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.platform_management.features.user_management.api.UserCreateRequest;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface UserManager {

    void createUser(UserCreateRequest userCreateRequest);

    List<Map<String, Object>> getUsers();

    void makeUserAdmin(String username);

    /** Assignable realm roles that exist in Keycloak. */
    Set<String> getAssignableRoles();

    /** The assignable realm roles the user has. */
    Set<String> getUserRoles(String username);

    /**
     * Sets the assignable realm roles of the user; other roles of the user stay as they are.
     *
     * @param actingUsername the administrator who changes the roles
     * @return the assignable realm roles the user has afterwards
     */
    Set<String> setUserRoles(String username, Set<String> roles, String actingUsername);

    void deleteUser(String username);
}

