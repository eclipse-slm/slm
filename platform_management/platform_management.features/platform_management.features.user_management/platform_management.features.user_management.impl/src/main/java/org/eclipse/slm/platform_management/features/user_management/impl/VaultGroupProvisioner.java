package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.vault.client.exceptions.VaultRuntimeException;
import org.eclipse.slm.vault.model.acl.GroupType;

import java.util.List;

/**
 * Vault side of a Keycloak group that can own objects: an external Vault group with a JWT group alias named like the
 * full path of the Keycloak group (e.g. {@code /users/<id>} or {@code /userGroups/team-a}). The Vault login of a user
 * maps the groups claim of the token to these aliases, so the policies of the owned objects (secrets of resources,
 * credentials, ...) that the services attach to the Vault group apply to all members.
 */
class VaultGroupProvisioner {

    private final VaultClient vaultAdminClient;

    VaultGroupProvisioner(VaultClient vaultAdminClient) {
        this.vaultAdminClient = vaultAdminClient;
    }

    /** Creates the external Vault group and its JWT alias; both steps are idempotent, existing policies are kept. */
    void ensureGroupWithAlias(String fullPathGroupId) {
        try {
            this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
        } catch (VaultGroupNotFoundException e) {
            this.vaultAdminClient.acl().createOrUpdateGroup(fullPathGroupId, GroupType.EXTERNAL, List.of());
        }
        var vaultGroup = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
        if (vaultGroup.getAlias() != null && vaultGroup.getAlias().getId() != null) {
            return;
        }
        var mountAccessor = this.vaultAdminClient.auth().getJwtAuthMethod().getAccessor();
        try {
            this.vaultAdminClient.auth().addJwtGroupAlias(fullPathGroupId, mountAccessor, vaultGroup.getId());
        } catch (VaultRuntimeException e) {
            if (e.getCause() == null || e.getCause().getMessage() == null
                    || !e.getCause().getMessage().contains("combination of mount and group alias name is already in use")) {
                throw e;
            }
        }
    }

    /** Policies attached to the Vault group, empty if there is no Vault group. */
    List<String> getPolicies(String fullPathGroupId) {
        try {
            var policies = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId).getPolicies();
            return policies == null ? List.of() : List.copyOf(policies);
        } catch (VaultGroupNotFoundException e) {
            return List.of();
        }
    }

    /** Removes the JWT alias and the Vault group; a missing group is ignored. */
    void deleteGroupWithAlias(String fullPathGroupId) {
        try {
            var vaultGroup = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
            if (vaultGroup.getAlias() != null && vaultGroup.getAlias().getId() != null) {
                this.vaultAdminClient.auth().removeJwtGroupAlias(vaultGroup.getAlias().getId());
            }
            this.vaultAdminClient.acl().deleteGroupByName(fullPathGroupId);
        } catch (VaultGroupNotFoundException ignored) {
            // nothing to delete
        }
    }
}
