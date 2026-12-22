package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.vault.client.exceptions.VaultRuntimeException;
import org.eclipse.slm.vault.model.acl.GroupType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Vault side of a Keycloak group that can own objects: an external Vault group with a JWT group alias named like the
 * full path of the Keycloak group (e.g. {@code /users/<id>} or {@code /userGroups/team-a}). The Vault login of a user
 * maps the groups claim of the token to these aliases, so the policy of the group applies to all members. That policy
 * covers the secrets of everything the group owns, see {@link OwnerGroupVault}: it is assigned once, here, and the
 * services never change the policies of a group.
 */
class VaultGroupProvisioner {

    private static final Logger LOG = LoggerFactory.getLogger(VaultGroupProvisioner.class);

    private final VaultClient vaultAdminClient;

    VaultGroupProvisioner(VaultClient vaultAdminClient) {
        this.vaultAdminClient = vaultAdminClient;
    }

    /** Creates the external Vault group, its policy and its JWT alias; idempotent, completes an existing group. */
    void ensureGroupWithAlias(String fullPathGroupId) {
        try {
            this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
        } catch (VaultGroupNotFoundException e) {
            this.vaultAdminClient.acl().createOrUpdateGroup(fullPathGroupId, GroupType.EXTERNAL, List.of());
        }
        var vaultGroup = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
        var policyName = OwnerGroupVault.policyName(vaultGroup.getId());
        this.vaultAdminClient.acl().createOrUpdatePolicy(policyName, OwnerGroupVault.policyRules(vaultGroup.getId()));
        this.vaultAdminClient.acl().addPolicyToGroup(fullPathGroupId, policyName);
        if (vaultGroup.getAlias() != null && vaultGroup.getAlias().getId() != null) {
            return;
        }
        var mountAccessor = this.vaultAdminClient.auth().getJwtAuthMethod().getAccessor();
        try {
            this.vaultAdminClient.auth().addJwtGroupAlias(fullPathGroupId, mountAccessor, vaultGroup.getId());
        } catch (VaultRuntimeException e) {
            // A concurrent request for the same group may have been faster
            var alias = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId).getAlias();
            if (alias == null || alias.getId() == null) {
                throw e;
            }
        }
    }

    /** Policies attached to the Vault group besides its own one, empty if there is no Vault group. */
    List<String> getForeignPolicies(String fullPathGroupId) {
        try {
            var vaultGroup = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
            if (vaultGroup.getPolicies() == null) {
                return List.of();
            }
            var ownPolicy = OwnerGroupVault.policyName(vaultGroup.getId());
            return vaultGroup.getPolicies().stream().filter(policy -> !policy.equals(ownPolicy)).toList();
        } catch (VaultGroupNotFoundException e) {
            return List.of();
        }
    }

    /** Removes the JWT alias, the Vault group and its policy; a missing group is ignored. */
    void deleteGroupWithAlias(String fullPathGroupId) {
        try {
            var vaultGroup = this.vaultAdminClient.acl().getGroupByName(fullPathGroupId);
            if (vaultGroup.getAlias() != null && vaultGroup.getAlias().getId() != null) {
                this.vaultAdminClient.auth().removeJwtGroupAlias(vaultGroup.getAlias().getId());
            }
            this.vaultAdminClient.acl().deleteGroupByName(fullPathGroupId);
            this.deletePolicy(OwnerGroupVault.policyName(vaultGroup.getId()));
        } catch (VaultGroupNotFoundException ignored) {
            // nothing to delete
        }
    }

    /** The group is gone and its id is never used again, so a policy that is left behind gives nobody access. */
    private void deletePolicy(String policyName) {
        try {
            this.vaultAdminClient.acl().deletePolicy(policyName);
        } catch (RuntimeException e) {
            LOG.warn("Could not delete the policy '{}' of a deleted group", policyName, e);
        }
    }
}
