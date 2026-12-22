package org.eclipse.slm.platform_management.features.user_management.impl;

import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;
import org.eclipse.slm.common.credentials.CredentialsManager;
import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.platform_management.features.user_management.api.UserGroupCreateRequest;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientAcl;
import org.eclipse.slm.vault.client.VaultClientAuth;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.vault.client.exceptions.VaultRuntimeException;
import org.eclipse.slm.vault.model.acl.Group;
import org.eclipse.slm.vault.model.acl.GroupType;
import org.eclipse.slm.vault.model.auth.AuthMethod;
import org.eclipse.slm.vault.model.auth.JwtGroupAlias;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.GroupResource;
import org.keycloak.admin.client.resource.GroupsResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.GroupRepresentation;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserGroupManagerTest {

    private static final String PATH = "/userGroups/team-a";
    private static final String VAULT_GROUP_ID = "00000000-0000-0000-0000-0000000000aa";
    private static final String GROUP_POLICY = OwnerGroupVault.policyName(VAULT_GROUP_ID);

    private RealmResource realm;
    private GroupsResource groups;
    private VaultClientAcl acl;
    private VaultClientAuth auth;
    private KeycloakAdminClient keycloakAdminClient;
    private OwnerGroupUsageClient usageClient;
    private CredentialsManager credentialsManager;
    private UserGroupManager manager;

    private final GroupRepresentation parent = group("p-id", "userGroups");
    private final GroupRepresentation teamA = group("a-id", "team-a");

    private static GroupRepresentation group(String id, String name) {
        var group = new GroupRepresentation();
        group.setId(id);
        group.setName(name);
        return group;
    }

    @BeforeEach
    void setUp() {
        var registration = mock(MultiTenantKeycloakRegistration.class);
        this.realm = mock(RealmResource.class);
        this.groups = mock(GroupsResource.class);
        when(registration.getDefaultRealm()).thenReturn("fabos");
        when(registration.getRealmResource("fabos")).thenReturn(this.realm);
        lenient().when(this.realm.groups()).thenReturn(this.groups);
        lenient().when(this.realm.getGroupByPath("/userGroups")).thenReturn(this.parent);

        var vaultClient = mock(VaultClient.class);
        this.acl = mock(VaultClientAcl.class);
        this.auth = mock(VaultClientAuth.class);
        lenient().when(vaultClient.acl()).thenReturn(this.acl);
        lenient().when(vaultClient.auth()).thenReturn(this.auth);
        var vaultClientFactory = mock(VaultClientFactory.class);
        when(vaultClientFactory.createAdminClient()).thenReturn(vaultClient);

        this.keycloakAdminClient = mock(KeycloakAdminClient.class);
        this.usageClient = mock(OwnerGroupUsageClient.class);
        this.credentialsManager = mock(CredentialsManager.class);
        this.manager = new UserGroupManager(registration, this.keycloakAdminClient, vaultClientFactory, this.usageClient,
                this.credentialsManager);
    }

    private GroupResource groupResource(String id) {
        var resource = mock(GroupResource.class, RETURNS_DEEP_STUBS);
        when(this.groups.group(id)).thenReturn(resource);
        return resource;
    }

    private Group vaultGroup(String aliasId, String... policies) {
        var group = new Group();
        group.setId(VAULT_GROUP_ID);
        group.setName("userGroups/team-a");
        group.setPolicies(new ArrayList<>(List.of(policies)));
        if (aliasId != null) {
            group.setAlias(new JwtGroupAlias(null, null, aliasId, null, null, null, null, null, null, null));
        }
        return group;
    }

    @Test
    void createsKeycloakGroupVaultGroupAndAlias() {
        when(this.realm.getGroupByPath(PATH)).thenThrow(new NotFoundException()).thenReturn(this.teamA);
        var parentResource = this.groupResource("p-id");
        when(parentResource.subGroup(any())).thenReturn(Response.status(201).build());
        this.groupResource("a-id");
        when(this.acl.getGroupByName(PATH))
                .thenThrow(new VaultGroupNotFoundException("userGroups/team-a"))
                .thenReturn(this.vaultGroup(null));
        var jwtMethod = mock(AuthMethod.class);
        when(jwtMethod.getAccessor()).thenReturn("auth_jwt_1");
        when(this.auth.getJwtAuthMethod()).thenReturn(jwtMethod);

        var created = this.manager.createUserGroup(new UserGroupCreateRequest("team-a", "Team A"));

        assertThat(created.getPath()).isEqualTo(PATH);
        verify(this.acl).createOrUpdateGroup(PATH, GroupType.EXTERNAL, List.of());
        verify(this.acl).createOrUpdatePolicy(GROUP_POLICY, OwnerGroupVault.policyRules(VAULT_GROUP_ID));
        verify(this.acl).addPolicyToGroup(PATH, GROUP_POLICY);
        verify(this.auth).addJwtGroupAlias(PATH, "auth_jwt_1", VAULT_GROUP_ID);
    }

    @Test
    void createIsIdempotentAndKeepsTheVaultGroup() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        this.groupResource("a-id");
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id", "resource_1"));

        this.manager.createUserGroup(new UserGroupCreateRequest("team-a", null));

        verify(this.groups, never()).group("p-id");
        verify(this.acl, never()).createOrUpdateGroup(anyString(), any(), any());
        verify(this.auth, never()).addJwtGroupAlias(anyString(), anyString(), anyString());
    }

    @Test
    void aliasCreatedByAConcurrentRequestIsAccepted() {
        this.aliasCreationFails();
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup(null), this.vaultGroup(null), this.vaultGroup("alias-id"));

        assertThat(this.manager.createUserGroup(new UserGroupCreateRequest("team-a", null)).getPath()).isEqualTo(PATH);
    }

    @Test
    void failedAliasCreationIsReported() {
        this.aliasCreationFails();
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup(null));

        assertThatThrownBy(() -> this.manager.createUserGroup(new UserGroupCreateRequest("team-a", null)))
                .isInstanceOf(VaultRuntimeException.class);
    }

    private void aliasCreationFails() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        lenient().when(this.groups.group("a-id")).thenReturn(mock(GroupResource.class, RETURNS_DEEP_STUBS));
        var jwtMethod = mock(AuthMethod.class);
        when(jwtMethod.getAccessor()).thenReturn("auth_jwt_1");
        when(this.auth.getJwtAuthMethod()).thenReturn(jwtMethod);
        org.mockito.Mockito.doThrow(new VaultRuntimeException("400", new RuntimeException()))
                .when(this.auth).addJwtGroupAlias(anyString(), anyString(), anyString());
    }

    @Test
    void invalidNamesAreRejected() {
        assertThatThrownBy(() -> this.manager.deleteUserGroup("../users/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> this.manager.createUserGroup(new UserGroupCreateRequest("Team A", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void groupThatOwnsObjectsInAServiceIsNotDeleted() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id"));
        when(this.usageClient.getUsage(PATH)).thenReturn(Map.of("service-management", Map.of("SERVICE_INSTANCE", 1L)));

        assertThatThrownBy(() -> this.manager.deleteUserGroup("team-a"))
                .isInstanceOf(UserGroupInUseException.class)
                .hasMessageContaining("SERVICE_INSTANCE");
        verify(this.acl, never()).deleteGroupByName(anyString());
        verify(this.groups, never()).group("a-id");
    }

    @Test
    void groupWithCredentialsIsNotDeleted() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id", GROUP_POLICY));
        when(this.usageClient.getUsage(PATH)).thenReturn(Map.of());
        when(this.credentialsManager.countCredentialsOfOwnerGroup(PATH)).thenReturn(3L);

        assertThatThrownBy(() -> this.manager.deleteUserGroup("team-a")).isInstanceOf(UserGroupInUseException.class)
                .hasMessageContaining("credentials=3");
        verify(this.acl, never()).deleteGroupByName(anyString());
    }

    @Test
    void groupWithOtherVaultPoliciesIsNotDeleted() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id", GROUP_POLICY, "other_1"));
        when(this.usageClient.getUsage(PATH)).thenReturn(Map.of());

        assertThatThrownBy(() -> this.manager.deleteUserGroup("team-a")).isInstanceOf(UserGroupInUseException.class);
        verify(this.acl, never()).deleteGroupByName(anyString());
    }

    @Test
    void groupIsNotDeletedWhenAServiceCannotBeAsked() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id"));
        when(this.usageClient.getUsage(PATH)).thenThrow(new IllegalStateException("down"));

        assertThatThrownBy(() -> this.manager.deleteUserGroup("team-a"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(this.acl, never()).deleteGroupByName(anyString());
    }

    @Test
    void unusedGroupIsDeletedWithAliasAndVaultGroup() {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.acl.getGroupByName(PATH)).thenReturn(this.vaultGroup("alias-id", GROUP_POLICY));
        when(this.usageClient.getUsage(PATH)).thenReturn(Map.of());
        var teamResource = this.groupResource("a-id");

        this.manager.deleteUserGroup("team-a");

        verify(this.auth).removeJwtGroupAlias("alias-id");
        verify(this.acl).deleteGroupByName(PATH);
        verify(this.acl).deletePolicy(GROUP_POLICY);
        verify(teamResource).remove();
    }

    @Test
    void unknownGroupIsNotFound() {
        when(this.realm.getGroupByPath(PATH)).thenThrow(new NotFoundException());

        assertThatThrownBy(() -> this.manager.deleteUserGroup("team-a")).isInstanceOf(UserGroupNotFoundException.class);
        assertThatThrownBy(() -> this.manager.addMember("team-a", "alice")).isInstanceOf(UserGroupNotFoundException.class);
    }

    @Test
    void memberIsAddedByUsername() throws Exception {
        when(this.realm.getGroupByPath(PATH)).thenReturn(this.teamA);
        when(this.keycloakAdminClient.getUserId("service-account-agent-a")).thenReturn("u-id");
        var users = mock(UsersResource.class);
        var user = mock(UserResource.class);
        when(this.realm.users()).thenReturn(users);
        when(users.get("u-id")).thenReturn(user);

        this.manager.addMember("team-a", "service-account-agent-a");

        verify(user).joinGroup(eq("a-id"));
    }
}
