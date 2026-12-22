package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.credentials.CredentialsManager;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.eclipse.slm.platform_management.features.user_management.api.UserCreateRequest;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientAcl;
import org.eclipse.slm.vault.client.VaultClientAuth;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.model.acl.Group;
import org.eclipse.slm.vault.model.auth.JwtGroupAlias;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserManagerImplTest {

    private static final String DEFAULT_REALM = "fabos";
    private static final String VAULT_GROUP_ID = "00000000-0000-0000-0000-0000000000aa";

    @Mock
    private MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    @Mock
    private VaultClientFactory vaultClientFactory;

    @Mock
    private KeycloakAdminClient keycloakAdminClient;

    @Mock
    private VaultClient vaultClient;

    @Mock
    private VaultClientAcl vaultClientAcl;

    @Mock
    private VaultClientAuth vaultClientAuth;

    @Mock
    private OwnerGroupUsageClient ownerGroupUsageClient;

    @Mock
    private CredentialsManager credentialsManager;

    private UserManagerImpl userManager;

    @BeforeEach
    void setUp() {
        when(vaultClientFactory.createAdminClient()).thenReturn(vaultClient);

        userManager = new UserManagerImpl(
                multiTenantKeycloakRegistration,
                vaultClientFactory,
                keycloakAdminClient,
                new UserRolePolicy(List.of("shift-lead")),
                ownerGroupUsageClient,
                credentialsManager);
    }

    @Nested
    class DeleteUserTests {

        @BeforeEach
        void setUpDeleteUserTests() {
            when(multiTenantKeycloakRegistration.getDefaultRealm()).thenReturn(DEFAULT_REALM);
        }

        @Test
        void deleteUser_deletesResources_whenUserCanBeDeleted() throws Exception {
            var username = "alice";
            var keycloakUserId = "user-1";
            var fullPathUserGroupId = "/users/user-1";

            when(vaultClient.acl()).thenReturn(vaultClientAcl);
            when(vaultClient.auth()).thenReturn(vaultClientAuth);

            when(keycloakAdminClient.getUserId(username)).thenReturn(keycloakUserId);
            when(keycloakAdminClient.getUserIdsAssignedToRole(UserManagerImpl.KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN))
                    .thenReturn(List.of("another-admin"));

            var vaultGroup = new Group();
            vaultGroup.setId(VAULT_GROUP_ID);
            vaultGroup.setAlias(new JwtGroupAlias(null, null, "alias-id", null, null, null, null, null, null, null));
            when(vaultClientAcl.getGroupByName(fullPathUserGroupId)).thenReturn(vaultGroup);

            userManager.deleteUser(username);

            verify(vaultClientAuth).removeJwtGroupAlias("alias-id");
            verify(vaultClientAcl).deleteGroupByName(fullPathUserGroupId);
            verify(vaultClientAcl).deletePolicy("owner-group_" + VAULT_GROUP_ID);
            verify(credentialsManager).deleteCredentialsOfOwnerGroup(fullPathUserGroupId);
            verify(keycloakAdminClient).deleteChildGroup(DEFAULT_REALM, keycloakUserId, UserManagerImpl.KEYCLOAK_PARENT_GROUP_USERS);
            verify(keycloakAdminClient).deleteUser(DEFAULT_REALM, keycloakUserId);
        }

        @Test
        void deleteUser_isRejectedAndKeepsEverything_whenUserStillOwnsObjects() throws Exception {
            when(keycloakAdminClient.getUserId("alice")).thenReturn("user-1");
            when(ownerGroupUsageClient.getUsage("/users/user-1"))
                    .thenReturn(Map.of("resource-management", Map.of("RESOURCE", 2L)));

            var exception = assertThrows(UserInUseException.class, () -> userManager.deleteUser("alice"));

            assertTrue(exception.getMessage().contains("RESOURCE=2"));
            assertNothingDeleted();
        }

        @Test
        void deleteUser_isRejectedAndKeepsEverything_whenAServiceCannotBeAsked() throws Exception {
            when(keycloakAdminClient.getUserId("alice")).thenReturn("user-1");
            when(ownerGroupUsageClient.getUsage("/users/user-1")).thenThrow(new IllegalStateException("down"));

            var exception = assertThrows(ResponseStatusException.class, () -> userManager.deleteUser("alice"));

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
            assertNothingDeleted();
        }

        private void assertNothingDeleted() throws Exception {
            verify(credentialsManager, never()).deleteCredentialsOfOwnerGroup(any());
            verify(vaultClient, never()).acl();
            verify(keycloakAdminClient, never()).deleteChildGroup(any(), any(), any());
            verify(keycloakAdminClient, never()).deleteUser(any(), any());
        }

        @Test
        void deleteUser_throwsLastAdminDeletionNotAllowedException_whenDeletingOnlyAdmin() throws Exception {
            var username = "admin";
            var keycloakUserId = "admin-user-id";

            when(keycloakAdminClient.getUserId(username)).thenReturn(keycloakUserId);
            when(keycloakAdminClient.getUserIdsAssignedToRole(UserManagerImpl.KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN))
                    .thenReturn(List.of(keycloakUserId));

            var exception = assertThrows(LastAdminDeletionNotAllowedException.class, () -> userManager.deleteUser(username));

            assertTrue(exception.getMessage().contains("at least one admin user must remain"));
            verify(keycloakAdminClient, never()).deleteUser(DEFAULT_REALM, keycloakUserId);
        }

        @Test
        void deleteUser_throwsUserNotFoundException_whenKeycloakUserDoesNotExist() throws Exception {
            var username = "ghost";
            when(keycloakAdminClient.getUserId(username)).thenThrow(new KeycloakUserNotFoundException(username));

            var exception = assertThrows(UserNotFoundException.class, () -> userManager.deleteUser(username));

            assertTrue(exception.getMessage().contains("User 'ghost' not found"));
        }
    }

    @Nested
    class CreateUserTests {

        @BeforeEach
        void setUpCreateUserTests() {
            when(multiTenantKeycloakRegistration.getDefaultRealm()).thenReturn(DEFAULT_REALM);
        }

        @Test
        void createUser_existingUser_throwsAlreadyExistsAndKeepsUser() throws Exception {
            var existingUser = new UserRepresentation();
            existingUser.setId("user-1");
            existingUser.setUsername("alice");
            when(keycloakAdminClient.getUsersOfRealm(DEFAULT_REALM)).thenReturn(List.of(existingUser));

            var request = new UserCreateRequest("Alice", "Alice", "Doe", "secret", false, "alice@example.org", false, Set.of());

            assertThrows(UserAlreadyExistsException.class, () -> userManager.createUser(request));
            verify(keycloakAdminClient, never()).createUser(any(), any());
            verify(keycloakAdminClient, never()).deleteUser(any(), any());
        }

        @Test
        void createUser_userWithSimilarName_isNotTreatedAsExisting() throws Exception {
            var otherUser = new UserRepresentation();
            otherUser.setId("user-1");
            otherUser.setUsername("alice2");
            when(keycloakAdminClient.getUsersOfRealm(DEFAULT_REALM)).thenReturn(List.of(otherUser));
            when(keycloakAdminClient.createUser(eq(DEFAULT_REALM), any()))
                    .thenThrow(new IllegalStateException("stop after the existence check"));
            when(keycloakAdminClient.getUserId("alice")).thenThrow(new KeycloakUserNotFoundException("alice"));

            var request = new UserCreateRequest("alice", "Alice", "Doe", "secret", false, "alice@example.org", false, Set.of());

            assertThrows(RuntimeException.class, () -> userManager.createUser(request));
            verify(keycloakAdminClient).createUser(eq(DEFAULT_REALM), any());
        }
    }

    @Nested
    class GetUsersTests {

        @BeforeEach
        void setUpGetUsersTests() {
            when(multiTenantKeycloakRegistration.getDefaultRealm()).thenReturn(DEFAULT_REALM);
        }

        @Test
        void getUsers_filtersServiceAccountsAndMapsAdminFlagAndFallbackValues() {
            var regularUser = new UserRepresentation();
            regularUser.setId("user-1");
            regularUser.setUsername("alice");
            regularUser.setFirstName(null);
            regularUser.setLastName("Doe");
            regularUser.setEmail(null);

            var serviceAccount = new UserRepresentation();
            serviceAccount.setId("user-2");
            serviceAccount.setUsername("service-account-operator");

            when(keycloakAdminClient.getUserIdsAssignedToRole(UserManagerImpl.KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN))
                    .thenReturn(List.of("user-1"));
            when(keycloakAdminClient.getUsersOfRealm(DEFAULT_REALM)).thenReturn(List.of(regularUser, serviceAccount));

            List<Map<String, Object>> users = userManager.getUsers();

            assertEquals(1, users.size());
            var userEntry = users.getFirst();
            assertEquals("alice", userEntry.get("username"));
            assertEquals("", userEntry.get("firstName"));
            assertEquals("Doe", userEntry.get("lastName"));
            assertEquals("", userEntry.get("email"));
            assertTrue((Boolean) userEntry.get("admin"));
        }
    }

    @Nested
    class MakeUserAdminTests {

        @Test
        void makeUserAdmin_assignsAdminRole_whenUserExists() throws Exception {
            var username = "alice";
            var userId = "user-1";
            when(keycloakAdminClient.getUserId(username)).thenReturn(userId);

            userManager.makeUserAdmin(username);

            verify(keycloakAdminClient).assignUserToRealmRole(UserManagerImpl.KEYCLOAK_REALM_ROLE_NAME_SLM_ADMIN, userId);
        }

        @Test
        void makeUserAdmin_throwsUserNotFoundException_whenUserDoesNotExist() throws Exception {
            var username = "ghost";
            when(keycloakAdminClient.getUserId(username)).thenThrow(new KeycloakUserNotFoundException(username));

            RuntimeException exception = assertThrows(RuntimeException.class, () -> userManager.makeUserAdmin(username));

            assertInstanceOf(UserNotFoundException.class, exception);
            assertFalse(exception.getMessage().isBlank());
        }
    }

    @Nested
    class UserRolesTests {

        private static final String ALICE = "id-alice";

        @BeforeEach
        void setUpRoles() throws Exception {
            lenient().when(multiTenantKeycloakRegistration.getDefaultRealm()).thenReturn(DEFAULT_REALM);
            lenient().when(keycloakAdminClient.getUserId("alice")).thenReturn(ALICE);
            lenient().when(keycloakAdminClient.getAllRolesOfRealm()).thenReturn(
                    List.of("slm-user", "slm-admin", "slm-approver", "slm-operator", "slm-agent", "slm-device",
                                    "slm-system", "shift-lead").stream()
                            .map(name -> new RoleRepresentation(name, null, false)).toList());
        }

        private void aliceHas(String... roles) {
            lenient().when(keycloakAdminClient.getRealmRolesOfUser(ALICE)).thenReturn(Set.of(roles));
        }

        private void verifyNothingChanged() {
            verify(keycloakAdminClient, never()).assignRealmRolesToUser(any(), anyCollection());
            verify(keycloakAdminClient, never()).removeRealmRolesFromUser(any(), anyCollection());
            verify(keycloakAdminClient, never()).logoutUser(any());
        }

        private UserRepresentation user(String id, String username, boolean enabled) {
            var user = new UserRepresentation();
            user.setId(id);
            user.setUsername(username);
            user.setEnabled(enabled);
            return user;
        }

        @Test
        void returnsOnlyAssignableRoles() {
            aliceHas("slm-user", "default-roles-fabos", "slm-operator", "shift-lead");

            assertEquals(Set.of("slm-operator", "shift-lead"), userManager.getUserRoles("alice"));
            assertEquals(Set.of("slm-admin", "slm-approver", "slm-operator", "slm-agent", "slm-device", "shift-lead"),
                    userManager.getAssignableRoles());
        }

        @Test
        void assignsAndRevokesTheDifferenceAndEndsTheSessions() {
            aliceHas("slm-user", "slm-operator");

            userManager.setUserRoles("alice", Set.of("slm-approver"), "admin");

            verify(keycloakAdminClient).removeRealmRolesFromUser(ALICE, Set.of("slm-operator"));
            verify(keycloakAdminClient).assignRealmRolesToUser(ALICE, Set.of("slm-approver"));
            verify(keycloakAdminClient).logoutUser(ALICE);
        }

        @Test
        void onlyAssigningRolesKeepsTheSessions() {
            aliceHas("slm-operator");

            userManager.setUserRoles("alice", Set.of("slm-operator", "slm-approver"), "admin");

            verify(keycloakAdminClient).assignRealmRolesToUser(ALICE, Set.of("slm-approver"));
            verify(keycloakAdminClient, never()).logoutUser(any());
        }

        @Test
        void becomingAnAgentEndsTheSessions() {
            aliceHas("slm-operator");

            userManager.setUserRoles("alice", Set.of("slm-operator", "slm-agent"), "admin");

            verify(keycloakAdminClient).logoutUser(ALICE);
        }

        @Test
        void unchangedRolesDoNothing() {
            aliceHas("slm-operator");

            userManager.setUserRoles("alice", Set.of("slm-operator"), "admin");

            verifyNothingChanged();
        }

        @Test
        void rejectsInternalAndUnknownRoles() {
            for (var role : List.of("slm-system", "slm-user", "slm-resource-reader", "unknown")) {
                assertThrows(InvalidUserRolesException.class,
                        () -> userManager.setUserRoles("alice", Set.of(role), "admin"));
            }
            verifyNothingChanged();
        }

        @Test
        void rejectsAgentsAndDevicesAsAdminOrApprover() {
            for (var restricted : List.of("slm-agent", "slm-device")) {
                for (var privileged : List.of("slm-admin", "slm-approver")) {
                    assertThrows(InvalidUserRolesException.class,
                            () -> userManager.setUserRoles("alice", Set.of(restricted, privileged), "admin"));
                }
            }
            verifyNothingChanged();
        }

        @Test
        void adminsCannotRevokeTheirOwnAdminRole() throws Exception {
            when(keycloakAdminClient.getUserId("Alice")).thenReturn(ALICE);
            aliceHas("slm-admin");

            assertThrows(AdminRoleRevocationNotAllowedException.class,
                    () -> userManager.setUserRoles("Alice", Set.of(), "alice"));
            verifyNothingChanged();
        }

        @Test
        void theLastEnabledAdminKeepsTheRole() {
            aliceHas("slm-admin");
            when(keycloakAdminClient.getUserIdsAssignedToRole("slm-admin")).thenReturn(List.of(ALICE, "id-bob", "id-sa"));
            when(keycloakAdminClient.getUsersOfRealm(DEFAULT_REALM)).thenReturn(List.of(user(ALICE, "alice", true),
                    user("id-bob", "bob", false), user("id-sa", "service-account-x", true)));

            assertThrows(AdminRoleRevocationNotAllowedException.class,
                    () -> userManager.setUserRoles("alice", Set.of(), "admin"));
            verifyNothingChanged();
        }

        @Test
        void revokesAdminIfAnotherAdminRemains() {
            aliceHas("slm-admin");
            when(keycloakAdminClient.getUserIdsAssignedToRole("slm-admin")).thenReturn(List.of(ALICE, "id-bob"));
            when(keycloakAdminClient.getUsersOfRealm(DEFAULT_REALM))
                    .thenReturn(List.of(user(ALICE, "alice", true), user("id-bob", "bob", true)));

            userManager.setUserRoles("alice", Set.of(), "bob");

            verify(keycloakAdminClient).removeRealmRolesFromUser(ALICE, Set.of("slm-admin"));
        }

        @Test
        void anAgentCannotBecomeAdminThroughTheAdminEndpoint() {
            aliceHas("slm-agent");

            assertThrows(InvalidUserRolesException.class, () -> userManager.makeUserAdmin("alice"));
            verify(keycloakAdminClient, never()).assignUserToRealmRole(any(), any());
        }

        @Test
        void serviceAccountsAreNotUsers() {
            assertThrows(UserNotFoundException.class,
                    () -> userManager.setUserRoles("service-account-x", Set.of("slm-admin"), "admin"));
        }

        @Test
        void aUserWithInvalidRolesIsNotCreated() throws Exception {
            var request = new UserCreateRequest("eve", "Eve", "Doe", "secret", false, "eve@example.org", true,
                    Set.of("slm-agent"));

            assertThrows(InvalidUserRolesException.class, () -> userManager.createUser(request));
            verify(keycloakAdminClient, never()).createUser(any(), any());
        }
    }

    @Test
    void reservedRolesCannotBeConfiguredAsAssignable() {
        assertThrows(IllegalArgumentException.class, () -> new UserRolePolicy(List.of("slm-system")));
    }
}
