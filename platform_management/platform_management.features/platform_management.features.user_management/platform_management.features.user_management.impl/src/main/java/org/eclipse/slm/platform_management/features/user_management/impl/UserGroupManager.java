package org.eclipse.slm.platform_management.features.user_management.impl;

import jakarta.ws.rs.NotFoundException;
import org.eclipse.slm.common.credentials.CredentialsManager;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroup;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupCreateRequest;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupsRestApiConfig;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Shared user groups (teams) below {@code /userGroups}. Unlike the personal groups of the users ({@code /users/<id>})
 * they are created explicitly, by an admin or the installer, and can own objects of several members, e.g. the
 * resources an autonomous agent works on. Each group gets an external Vault group with a JWT alias named like its
 * full path, so that its Vault policy applies to the members.
 * <p>
 * A group that still owns objects is not deleted: the access policies of the services refer to the path of the group,
 * so a new group with the same path would inherit the access to them.
 */
@Component
public class UserGroupManager {

    private static final Logger LOG = LoggerFactory.getLogger(UserGroupManager.class);

    private static final Pattern NAME_PATTERN = Pattern.compile(UserGroupCreateRequest.NAME_PATTERN);

    private final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;
    private final KeycloakAdminClient keycloakAdminClient;
    private final VaultGroupProvisioner vaultGroupProvisioner;
    private final OwnerGroupUsageClient ownerGroupUsageClient;
    private final CredentialsManager credentialsManager;

    public UserGroupManager(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                            KeycloakAdminClient keycloakAdminClient,
                            VaultClientFactory vaultClientFactory,
                            OwnerGroupUsageClient ownerGroupUsageClient,
                            CredentialsManager credentialsManager) {
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
        this.keycloakAdminClient = keycloakAdminClient;
        this.vaultGroupProvisioner = new VaultGroupProvisioner(vaultClientFactory.createAdminClient());
        this.ownerGroupUsageClient = ownerGroupUsageClient;
        this.credentialsManager = credentialsManager;
    }

    public static String fullPath(String name) {
        return "/" + UserGroupsRestApiConfig.PARENT_GROUP + "/" + name;
    }

    public List<UserGroup> getUserGroups() {
        var realm = this.realm();
        var parent = this.getParentGroup(realm);
        var groups = new ArrayList<UserGroup>();
        for (var group : realm.groups().group(parent.getId()).getSubGroups(0, Integer.MAX_VALUE, false)) {
            groups.add(this.toUserGroup(realm, group));
        }
        groups.sort(Comparator.comparing(UserGroup::getName));
        return groups;
    }

    /**
     * Creates the group in Keycloak (if missing) and its Vault group with alias (if missing). Idempotent, so it also
     * repairs a group that was created in Keycloak only.
     */
    public UserGroup createUserGroup(UserGroupCreateRequest request) {
        var name = validName(request.getName());
        var realm = this.realm();
        var group = this.findGroup(realm, name).orElseGet(() -> this.createKeycloakGroup(realm, name, request.getDescription()));
        this.vaultGroupProvisioner.ensureGroupWithAlias(fullPath(name));
        LOG.info("User group '{}' is ready to own objects", fullPath(name));
        return this.toUserGroup(realm, group);
    }

    public void deleteUserGroup(String name) {
        validName(name);
        var fullPath = fullPath(name);
        var realm = this.realm();
        var group = this.findGroup(realm, name)
                .orElseThrow(() -> new UserGroupNotFoundException("User group '" + fullPath + "' not found"));

        var credentials = this.credentialsManager.countCredentialsOfOwnerGroup(fullPath);
        var vaultPolicies = this.vaultGroupProvisioner.getForeignPolicies(fullPath);
        Map<String, Map<String, Long>> serviceUsage;
        try {
            serviceUsage = this.ownerGroupUsageClient.getUsage(fullPath);
        } catch (IllegalStateException e) {
            LOG.warn("Cannot check whether user group '{}' owns objects: {}", fullPath, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cannot check whether user group '"
                    + fullPath + "' still owns objects, not deleted: " + e.getMessage(), e);
        }
        if (credentials > 0 || !vaultPolicies.isEmpty() || !serviceUsage.isEmpty()) {
            var owned = new LinkedHashMap<String, Object>(serviceUsage);
            if (credentials > 0) {
                owned.put("credentials", credentials);
            }
            if (!vaultPolicies.isEmpty()) {
                owned.put("vault-policies", vaultPolicies.size());
            }
            throw new UserGroupInUseException("User group '" + fullPath + "' still owns objects " + owned
                    + ": delete them or give them to another group first");
        }

        this.vaultGroupProvisioner.deleteGroupWithAlias(fullPath);
        realm.groups().group(group.getId()).remove();
        LOG.info("Deleted user group '{}'", fullPath);
    }

    public void addMember(String name, String username) {
        var realm = this.realm();
        var group = this.getGroup(realm, name);
        realm.users().get(this.getUserId(username)).joinGroup(group.getId());
        LOG.info("Added '{}' to user group '{}'", username, fullPath(name));
    }

    public void removeMember(String name, String username) {
        var realm = this.realm();
        var group = this.getGroup(realm, name);
        realm.users().get(this.getUserId(username)).leaveGroup(group.getId());
        LOG.info("Removed '{}' from user group '{}'", username, fullPath(name));
    }

    private static String validName(String name) {
        if (name == null || !NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid user group name '" + name + "'");
        }
        return name;
    }

    private RealmResource realm() {
        return this.multiTenantKeycloakRegistration.getRealmResource(this.multiTenantKeycloakRegistration.getDefaultRealm());
    }

    private GroupRepresentation getParentGroup(RealmResource realm) {
        try {
            return realm.getGroupByPath("/" + UserGroupsRestApiConfig.PARENT_GROUP);
        } catch (NotFoundException e) {
            throw new UserManagementRuntimeException("Parent group '/" + UserGroupsRestApiConfig.PARENT_GROUP
                    + "' does not exist in Keycloak");
        }
    }

    private Optional<GroupRepresentation> findGroup(RealmResource realm, String name) {
        try {
            return Optional.ofNullable(realm.getGroupByPath(fullPath(validName(name))));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    private GroupRepresentation getGroup(RealmResource realm, String name) {
        return this.findGroup(realm, name)
                .orElseThrow(() -> new UserGroupNotFoundException("User group '" + fullPath(name) + "' not found"));
    }

    private GroupRepresentation createKeycloakGroup(RealmResource realm, String name, String description) {
        var parent = this.getParentGroup(realm);
        var group = new GroupRepresentation();
        group.setName(name);
        group.setDescription(description);
        try (var response = realm.groups().group(parent.getId()).subGroup(group)) {
            if (response.getStatus() != 201 && response.getStatus() != 409) {
                throw new UserManagementRuntimeException("Keycloak answered " + response.getStatus()
                        + " when creating user group '" + fullPath(name) + "'");
            }
        }
        return this.findGroup(realm, name)
                .orElseThrow(() -> new UserManagementRuntimeException("User group '" + fullPath(name) + "' not found after creation"));
    }

    private String getUserId(String username) {
        try {
            return this.keycloakAdminClient.getUserId(username);
        } catch (KeycloakUserNotFoundException e) {
            throw new UserNotFoundException("User '" + username + "' not found", e);
        }
    }

    private UserGroup toUserGroup(RealmResource realm, GroupRepresentation group) {
        var members = realm.groups().group(group.getId()).members(0, Integer.MAX_VALUE).stream()
                .map(UserRepresentation::getUsername)
                .sorted()
                .toList();
        return new UserGroup(group.getName(), fullPath(group.getName()), group.getDescription(), members);
    }
}
