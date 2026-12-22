package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.platform_management.features.user_management.api.UserRolesUpdateRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Only administrators that are persons change the roles of users. */
@SpringJUnitConfig(UserManagementRestControllerSecurityTest.MethodSecurityConfig.class)
class UserManagementRestControllerSecurityTest {

    private static final UserRolesUpdateRequest REQUEST = new UserRolesUpdateRequest(Set.of("slm-operator"));

    @Configuration
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(UserManagementRestController.class)
    static class MethodSecurityConfig {
    }

    @Autowired
    UserManagementRestController controller;

    @MockitoBean
    UserManager userManager;

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        SlmOperatorAccess.configureAgentClients(List.of());
    }

    private static void authenticate(String username, String client, String... roles) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("id")
                .claim("preferred_username", username).claim("azp", client).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(roles)));
    }

    private void assertDenied() {
        assertThrows(AccessDeniedException.class, () -> controller.setUserRoles("alice", REQUEST));
        verifyNoInteractions(userManager);
    }

    @Test
    void administratorsSetRoles() {
        authenticate("admin", "ui", "ROLE_slm-admin");

        controller.setUserRoles("alice", REQUEST);

        verify(userManager).setUserRoles("alice", Set.of("slm-operator"), "admin");
    }

    @Test
    void otherUsersNeitherReadNorSetRoles() {
        authenticate("bob", "ui", "ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-approver");

        assertThrows(AccessDeniedException.class, () -> controller.getUserRoles("alice"));
        assertThrows(AccessDeniedException.class, () -> controller.getAssignableRoles());
        assertDenied();
    }

    @Test
    void apiKeysCannotSetRoles() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("key", null, "API_KEY"));

        assertDenied();
    }

    @Test
    void agentsDevicesAndServiceAccountsCannotSetRoles() {
        authenticate("admin", "ui", "ROLE_slm-admin", "ROLE_slm-agent");
        assertDenied();
        authenticate("admin", "ui", "ROLE_slm-admin", "ROLE_slm-device");
        assertDenied();
        authenticate("service-account-x", "x", "ROLE_slm-admin");
        assertDenied();
    }

    @Test
    void anAgentClientWithTheTokenOfAnAdministratorCannotSetRoles() {
        SlmOperatorAccess.configureAgentClients(List.of("agent-gateway"));
        authenticate("admin", "agent-gateway", "ROLE_slm-admin");

        assertDenied();
    }
}
