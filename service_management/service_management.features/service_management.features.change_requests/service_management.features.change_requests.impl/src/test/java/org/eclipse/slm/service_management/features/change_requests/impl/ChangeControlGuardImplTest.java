package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestRequiredException;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChangeControlGuardImplTest {

    private static final UUID CONTROLLED = UUID.randomUUID();
    private static final UUID FREE = UUID.randomUUID();

    private ChangeControlGuardImpl guard;

    @BeforeEach
    void setUp() {
        var changeControl = mock(ChangeControlService.class);
        when(changeControl.isUnderChangeControl(CONTROLLED)).thenReturn(true);
        when(changeControl.isUnderChangeControl(FREE)).thenReturn(false);
        guard = new ChangeControlGuardImpl(changeControl);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        SlmOperatorAccess.configureAgentClients(List.of());
    }

    private static void authenticate(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("u", null, authorities));
    }

    private static ServiceOperation op(ChangeRequestAction action, UUID resource) {
        return new ServiceOperation(action, resource, UUID.randomUUID());
    }

    @Test
    void operatorMayDeployOnFreeResource() {
        authenticate("ROLE_slm-user", "ROLE_slm-operator");
        assertThatCode(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE))).doesNotThrowAnyException();
    }

    @Test
    void agentMayNotStartJobsDirectly() {
        authenticate("ROLE_slm-user", "ROLE_slm-agent");
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.UPDATE, FREE)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void controlledResourceNeedsChangeRequest() {
        authenticate("ROLE_slm-user", "ROLE_slm-operator");
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.UNDEPLOY, CONTROLLED)))
                .isInstanceOf(ChangeRequestRequiredException.class)
                // clients tell this conflict from others by the header
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                        ((ChangeRequestRequiredException) e).getHeaders().getFirst(ChangeRequestRequiredException.HEADER))
                        .isEqualTo("true"));
        authenticate("API_KEY");
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, CONTROLLED)))
                .isInstanceOf(ChangeRequestRequiredException.class);
    }

    @Test
    void rollbackPassesChangeControl() {
        authenticate("ROLE_slm-user", "ROLE_slm-operator");
        assertThatCode(() -> guard.check(op(ChangeRequestAction.ROLLBACK, CONTROLLED))).doesNotThrowAnyException();
        SecurityContextHolder.clearContext();
        assertThatCode(() -> guard.check(op(ChangeRequestAction.ROLLBACK, CONTROLLED))).doesNotThrowAnyException();
    }

    @Test
    void executionOfChangeRequestPassesForItsTargetOnly() {
        authenticate("ROLE_slm-user", "ROLE_slm-agent");
        var execution = new ChangeRequestExecutionScope.Execution(UUID.randomUUID(),
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType.STANDARD,
                java.util.Set.of(CONTROLLED), java.util.Set.of(), null);
        ChangeRequestExecutionScope.runAs(execution, () -> {
            assertThatCode(() -> guard.check(op(ChangeRequestAction.DEPLOY, CONTROLLED))).doesNotThrowAnyException();
            assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE)))
                    .isInstanceOf(ChangeRequestRequiredException.class);
            // an unknown resource never matches
            assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, null)))
                    .isInstanceOf(ChangeRequestRequiredException.class);
            // the instance must match for everything but a deploy
            assertThatThrownBy(() -> guard.check(new ServiceOperation(ChangeRequestAction.UPDATE, CONTROLLED,
                    UUID.randomUUID()))).isInstanceOf(ChangeRequestRequiredException.class);
            return null;
        });
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, CONTROLLED)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentRoleWinsOverOperatorRole() {
        authenticate("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-agent");
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void tokensOfConfiguredAgentClientsAreAgentsEvenWithTheRolesOfAPerson() {
        SlmOperatorAccess.configureAgentClients(List.of("mcp-server"));
        var exchanged = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none").subject("alice")
                        .claim("azp", "mcp-server").build(),
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-operator")));
        SecurityContextHolder.getContext().setAuthentication(exchanged);
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE)))
                .isInstanceOf(AccessDeniedException.class);
        SlmOperatorAccess.configureAgentClients(List.of());
        assertThatCode(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE))).doesNotThrowAnyException();
    }

    @Test
    void deviceRoleWinsOverOperatorRoleFromTheDefaultRole() {
        authenticate("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-device");
        assertThatThrownBy(() -> guard.check(op(ChangeRequestAction.DEPLOY, FREE)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void clientOfAServiceInstanceWithTheDeviceRoleCannotStartJobs() {
        // token of a per-instance client slm-service-<id> that reports device audit events
        var instanceClient = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                        .subject(UUID.randomUUID().toString())
                        .claim("azp", "slm-service-" + UUID.randomUUID()).build(),
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-device"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-operator")));
        SecurityContextHolder.getContext().setAuthentication(instanceClient);
        for (var action : List.of(ChangeRequestAction.DEPLOY, ChangeRequestAction.UPDATE)) {
            assertThatThrownBy(() -> guard.check(op(action, FREE)))
                    .isInstanceOf(AccessDeniedException.class)
                    .hasMessageContaining("devices");
        }
    }

    @Test
    void executionOfAChangeRequestPassesOnlyItsActionAndVersion() {
        var instance = UUID.randomUUID();
        var version = UUID.randomUUID();
        var execution = new org.eclipse.slm.service_management.features.change_requests.api.guard
                .ChangeRequestExecutionScope.Execution(UUID.randomUUID(),
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType.STANDARD,
                java.util.Set.of(CONTROLLED), java.util.Set.of(instance), "alice", ChangeRequestAction.UPDATE,
                version, "ui");
        org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope.runAs(
                execution, () -> {
                    assertThatCode(() -> guard.check(new ServiceOperation(ChangeRequestAction.UPDATE, CONTROLLED,
                            instance, version))).doesNotThrowAnyException();
                    // the version is not known yet (check before the job run exists)
                    assertThatCode(() -> guard.check(new ServiceOperation(ChangeRequestAction.UPDATE, CONTROLLED,
                            instance))).doesNotThrowAnyException();
                    assertThatThrownBy(() -> guard.check(new ServiceOperation(ChangeRequestAction.UPDATE, CONTROLLED,
                            instance, UUID.randomUUID()))).isInstanceOf(ChangeRequestRequiredException.class);
                    assertThatThrownBy(() -> guard.check(new ServiceOperation(ChangeRequestAction.UNDEPLOY,
                            CONTROLLED, instance))).isInstanceOf(ChangeRequestRequiredException.class);
                    return null;
                });
    }

    @Test
    void rolloutPassesUpdatesAndRollbacksOfItsTargets() {
        var instance = UUID.randomUUID();
        var execution = new org.eclipse.slm.service_management.features.change_requests.api.guard
                .ChangeRequestExecutionScope.Execution(UUID.randomUUID(),
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType.STANDARD,
                java.util.Set.of(CONTROLLED), java.util.Set.of(instance), "alice", ChangeRequestAction.ROLLOUT,
                null, null);
        org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope.runAs(
                execution, () -> {
                    assertThatCode(() -> guard.check(new ServiceOperation(ChangeRequestAction.UPDATE, CONTROLLED,
                            instance, UUID.randomUUID()))).doesNotThrowAnyException();
                    assertThatCode(() -> guard.check(new ServiceOperation(ChangeRequestAction.ROLLBACK, CONTROLLED,
                            instance, UUID.randomUUID()))).doesNotThrowAnyException();
                    assertThatThrownBy(() -> guard.check(new ServiceOperation(ChangeRequestAction.UNDEPLOY,
                            CONTROLLED, instance))).isInstanceOf(ChangeRequestRequiredException.class);
                    return null;
                });
    }
}
