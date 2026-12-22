package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.credentials.CredentialsManager;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakGroupNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakGroupRuntimeException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserRuntimeException;
import org.eclipse.slm.common.restserver.access.SlmRoles;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.platform_management.features.user_management.api.UserCreateRequest;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class UserManagerImpl implements UserManager {

    private static final Logger LOG = LoggerFactory.getLogger(UserManagerImpl.class);

    public static final String KEYCLOAK_PARENT_GROUP_USERS = "users";
    public static final String KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN = "slm-admin";
    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";

    private final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;
    private final VaultGroupProvisioner vaultGroupProvisioner;
    private final KeycloakAdminClient keycloakAdminClient;
    private final UserRolePolicy userRolePolicy;
    private final OwnerGroupUsageClient ownerGroupUsageClient;
    private final CredentialsManager credentialsManager;

    public UserManagerImpl(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                           VaultClientFactory vaultClientFactory,
                           KeycloakAdminClient keycloakAdminClient,
                           UserRolePolicy userRolePolicy,
                           OwnerGroupUsageClient ownerGroupUsageClient,
                           CredentialsManager credentialsManager) {
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
        this.vaultGroupProvisioner = new VaultGroupProvisioner(vaultClientFactory.createAdminClient());
        this.keycloakAdminClient = keycloakAdminClient;
        this.userRolePolicy = userRolePolicy;
        this.ownerGroupUsageClient = ownerGroupUsageClient;
        this.credentialsManager = credentialsManager;
    }

    @Override
    public void createUser(UserCreateRequest userCreateRequest) {
        var roles = rolesOfNewUser(userCreateRequest);
        this.userRolePolicy.validate(roles);
        this.requireRolesInKeycloak(roles);
        // Checked before the try block: its cleanup would delete the existing user.
        if (this.userExists(userCreateRequest.getUsername())) {
            throw new UserAlreadyExistsException("User '" + userCreateRequest.getUsername() + "' already exists");
        }
        try {
            var fullPathUserGroupId = this.configureKeycloakForUser(userCreateRequest, roles);
            this.vaultGroupProvisioner.ensureGroupWithAlias(fullPathUserGroupId);
            LOG.info("Successfully created user '{}'", userCreateRequest.getUsername());
        } catch (Exception e) {
            LOG.error("Error creating user '{}', trying to cleanup and delete user", userCreateRequest.getUsername(), e);
            // the new user cannot own anything yet, and the cleanup must not depend on the other services
            this.deleteUser(userCreateRequest.getUsername(), false);
            throw new UserManagementRuntimeException("Error creating user '" + userCreateRequest.getUsername() + "', cleaned up and delete user", e);
        }
    }

    /**
     * Deletes a user with their credentials. A user who still owns devices, clusters or service instances is not
     * deleted: nobody could use or remove them afterwards.
     */
    @Override
    public void deleteUser(String username) {
        this.deleteUser(username, true);
    }

    private synchronized void deleteUser(String username, boolean checkOwnedObjects) {
        try {
            var realm = this.multiTenantKeycloakRegistration.getDefaultRealm();
            var keycloakUserId = this.keycloakAdminClient.getUserId(username);
            this.validateAdminDeletion(keycloakUserId, username);
            var fullPathUserGroupId = "/" + KEYCLOAK_PARENT_GROUP_USERS + "/" + keycloakUserId;

            if (checkOwnedObjects) {
                this.checkOwnsNoObjects(username, fullPathUserGroupId);
                this.credentialsManager.deleteCredentialsOfOwnerGroup(fullPathUserGroupId);
            }
            this.vaultGroupProvisioner.deleteGroupWithAlias(fullPathUserGroupId);

            this.keycloakAdminClient.deleteChildGroup(realm, keycloakUserId, KEYCLOAK_PARENT_GROUP_USERS);
            this.keycloakAdminClient.deleteUser(realm, keycloakUserId);
            LOG.info("Successfully deleted user '{}'", username);
        } catch (Exception e) {
            if (e instanceof KeycloakUserNotFoundException) {
                throw new UserNotFoundException("User '" + username + "' not found", e);
            }
            if (e instanceof LastAdminDeletionNotAllowedException lastAdmin) {
                throw lastAdmin;
            }
            if (e instanceof UserInUseException inUse) {
                throw inUse;
            }
            if (e instanceof ResponseStatusException responseStatus) {
                throw responseStatus;
            }
            throw new UserManagementRuntimeException("Error deleting user '" + username + "'", e);
        }
    }

    /** Whether another enabled person has the admin role; service accounts do not count. */
    private boolean otherAdminExists(Collection<String> adminUserIds, String keycloakUserId) {
        return this.keycloakAdminClient.getUsersOfRealm(this.multiTenantKeycloakRegistration.getDefaultRealm())
                .stream()
                .filter(UserManagerImpl::isPerson)
                .filter(user -> !Boolean.FALSE.equals(user.isEnabled()))
                .map(UserRepresentation::getId)
                .anyMatch(id -> !id.equals(keycloakUserId) && adminUserIds.contains(id));
    }

    private static boolean isPerson(UserRepresentation user) {
        return user.getUsername() != null && !user.getUsername().startsWith(SERVICE_ACCOUNT_PREFIX);
    }

    private void checkOwnsNoObjects(String username, String fullPathUserGroupId) {
        Map<String, Map<String, Long>> usage;
        try {
            usage = this.ownerGroupUsageClient.getUsage(fullPathUserGroupId);
        } catch (IllegalStateException e) {
            LOG.warn("Cannot check whether user '{}' owns objects: {}", username, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cannot check whether user '" + username
                    + "' still owns objects, not deleted: " + e.getMessage(), e);
        }
        if (!usage.isEmpty()) {
            throw new UserInUseException("User '" + username + "' still owns objects " + usage + ": delete them first");
        }
    }

    private boolean userExists(String username) {
        // Exact match: the user search of Keycloak also returns users whose name only contains the given one. Keycloak
        // stores usernames in lower case.
        var realm = this.multiTenantKeycloakRegistration.getDefaultRealm();
        return this.keycloakAdminClient.getUsersOfRealm(realm)
                .stream()
                .anyMatch(user -> username.equalsIgnoreCase(user.getUsername()));
    }

    private void validateAdminDeletion(String keycloakUserId, String username) {
        var adminUserIds = this.keycloakAdminClient.getUserIdsAssignedToRole(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN);
        var isAdminUser = adminUserIds.contains(keycloakUserId);

        if (!isAdminUser) {
            return;
        }

        if (!this.otherAdminExists(adminUserIds, keycloakUserId)) {
            throw new LastAdminDeletionNotAllowedException(
                    "Cannot delete user '" + username + "' because at least one admin user must remain");
        }
    }

    private static Set<String> rolesOfNewUser(UserCreateRequest userCreateRequest) {
        var roles = new TreeSet<>(userCreateRequest.getRoles());
        if (userCreateRequest.isAdmin()) {
            roles.add(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN);
        }
        return roles;
    }

    private String configureKeycloakForUser(UserCreateRequest userCreateRequest, Set<String> roles)
            throws KeycloakGroupRuntimeException, KeycloakGroupNotFoundException, KeycloakUserNotFoundException, KeycloakUserRuntimeException {
        var realm = this.multiTenantKeycloakRegistration.getDefaultRealm();
        var keycloakUserRepresentation = new UserRepresentation();
        keycloakUserRepresentation.setUsername(userCreateRequest.getUsername());
        keycloakUserRepresentation.setEnabled(true);
        keycloakUserRepresentation.setEmail(userCreateRequest.getEmail());
        keycloakUserRepresentation.setFirstName(userCreateRequest.getFirstName());
        keycloakUserRepresentation.setLastName(userCreateRequest.getLastName());
        var createdKeycloakUser = this.keycloakAdminClient.createUser(realm, keycloakUserRepresentation);
        var keycloakUserId = UUID.fromString(createdKeycloakUser.getId());
        var fullPathUserGroupId = "/" + KEYCLOAK_PARENT_GROUP_USERS + "/" + keycloakUserId;

        this.keycloakAdminClient.setUserPassword(keycloakUserId.toString(), userCreateRequest.getPassword(), userCreateRequest.isPasswordTemporary());
        var allRoles = new LinkedHashSet<>(UserRolePolicy.BASE_ROLES);
        allRoles.addAll(roles);
        this.keycloakAdminClient.assignRealmRolesToUser(keycloakUserId.toString(), allRoles);

        this.keycloakAdminClient.createChildGroup(
                realm,
                keycloakUserId.toString(),
                "Group of user '" + userCreateRequest.getUsername() + "'",
                KEYCLOAK_PARENT_GROUP_USERS,
                Map.of());
        this.keycloakAdminClient.assignUserToGroup(realm, keycloakUserId.toString(), keycloakUserId);

        return fullPathUserGroupId;
    }

    @Override
    public List<Map<String, Object>> getUsers() {
        var realm = this.multiTenantKeycloakRegistration.getDefaultRealm();
        var adminUserIds = new HashSet<>(this.keycloakAdminClient.getUserIdsAssignedToRole(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN));

        var userIdsByRole = new LinkedHashMap<String, Set<String>>();
        for (var role : this.getAssignableRoles()) {
            userIdsByRole.put(role, KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN.equals(role)
                    ? adminUserIds
                    : new HashSet<>(this.keycloakAdminClient.getUserIdsAssignedToRole(role)));
        }

        return this.keycloakAdminClient.getUsersOfRealm(realm)
                .stream()
                .filter(UserManagerImpl::isPerson)
                .map(user -> Map.<String, Object>of(
                        "username", user.getUsername(),
                        "firstName", Objects.requireNonNullElse(user.getFirstName(), ""),
                        "lastName", Objects.requireNonNullElse(user.getLastName(), ""),
                        "email", Objects.requireNonNullElse(user.getEmail(), ""),
                        "admin", adminUserIds.contains(user.getId()),
                        "roles", userIdsByRole.entrySet().stream()
                                .filter(entry -> entry.getValue().contains(user.getId()))
                                .map(Map.Entry::getKey)
                                .toList()))
                .toList();
    }

    @Override
    public synchronized void makeUserAdmin(String username) {
        try {
            var userId = this.keycloakAdminClient.getUserId(username);
            var roles = this.assignableRolesOfUser(userId);
            roles.add(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN);
            this.userRolePolicy.validate(roles);
            this.keycloakAdminClient.assignUserToRealmRole(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN, userId);
            LOG.info("Successfully granted '{}' role to user '{}'", KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN, username);
        } catch (Exception e) {
            if (e instanceof KeycloakUserNotFoundException) {
                throw new UserNotFoundException("User '" + username + "' not found", e);
            }
            if (e instanceof InvalidUserRolesException invalidRoles) {
                throw invalidRoles;
            }
            throw new UserManagementRuntimeException(
                    "Error assigning role '" + KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN + "' to user '" + username + "'",
                    e);
        }
    }

    @Override
    public Set<String> getAssignableRoles() {
        var existingRoles = this.keycloakAdminClient.getAllRolesOfRealm().stream()
                .map(RoleRepresentation::getName)
                .collect(Collectors.toSet());
        return this.userRolePolicy.assignableRoles().stream()
                .filter(existingRoles::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public Set<String> getUserRoles(String username) {
        return this.assignableRolesOfUser(this.requireUserId(username));
    }

    /** Synchronized with the other changes of admins, so that two parallel changes cannot remove the last admin. */
    @Override
    public synchronized Set<String> setUserRoles(String username, Set<String> roles, String actingUsername) {
        this.userRolePolicy.validate(roles);
        var userId = this.requireUserId(username);
        var currentRoles = this.assignableRolesOfUser(userId);

        var added = new TreeSet<>(roles);
        added.removeAll(currentRoles);
        var revoked = new TreeSet<>(currentRoles);
        revoked.removeAll(roles);
        if (added.isEmpty() && revoked.isEmpty()) {
            return currentRoles;
        }
        this.requireRolesInKeycloak(added);
        if (revoked.contains(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN)) {
            this.validateAdminRevocation(userId, username, actingUsername);
        }

        // Revoked first: the roles of a user never exclude each other, not even for a moment or after an error
        if (!revoked.isEmpty()) {
            this.keycloakAdminClient.removeRealmRolesFromUser(userId, revoked);
        }
        this.keycloakAdminClient.assignRealmRolesToUser(userId, added);
        LOG.info("Roles of user '{}' changed by '{}': assigned {}, revoked {}", username, actingUsername, added, revoked);

        // The roles of agents and devices restrict a user, so assigning them takes rights away as well
        if (!revoked.isEmpty() || added.contains(SlmRoles.AGENT) || added.contains(SlmRoles.DEVICE)) {
            this.keycloakAdminClient.logoutUser(userId);
        }
        return this.assignableRolesOfUser(userId);
    }

    private void validateAdminRevocation(String userId, String username, String actingUsername) {
        if (username.equalsIgnoreCase(actingUsername)) {
            throw new AdminRoleRevocationNotAllowedException(
                    "Administrators cannot revoke their own admin role, another administrator has to do it");
        }
        var adminUserIds = this.keycloakAdminClient.getUserIdsAssignedToRole(KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN);
        if (!this.otherAdminExists(adminUserIds, userId)) {
            throw new AdminRoleRevocationNotAllowedException("Cannot revoke the admin role of user '" + username
                    + "' because at least one admin user must remain");
        }
    }

    private void requireRolesInKeycloak(Set<String> roles) {
        if (roles.isEmpty()) {
            return;
        }
        var missing = new TreeSet<>(roles);
        missing.removeAll(this.getAssignableRoles());
        if (!missing.isEmpty()) {
            throw new InvalidUserRolesException("Roles " + missing + " do not exist in Keycloak");
        }
    }

    private Set<String> assignableRolesOfUser(String userId) {
        var roles = new TreeSet<>(this.keycloakAdminClient.getRealmRolesOfUser(userId));
        roles.retainAll(this.userRolePolicy.assignableRoles());
        return roles;
    }

    /** Service accounts are not users: their roles belong to the installation or to the SLM. */
    private String requireUserId(String username) {
        if (username.toLowerCase().startsWith(SERVICE_ACCOUNT_PREFIX)) {
            throw new UserNotFoundException("User '" + username + "' not found");
        }
        try {
            return this.keycloakAdminClient.getUserId(username);
        } catch (KeycloakUserNotFoundException e) {
            throw new UserNotFoundException("User '" + username + "' not found", e);
        }
    }
}
