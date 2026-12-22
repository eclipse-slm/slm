package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceJobGuardImplTest {

    private final UUID controlled = UUID.randomUUID();
    private final UUID free = UUID.randomUUID();
    private final UUID broken = UUID.randomUUID();
    private final Set<UUID> asked = new HashSet<>();

    private final ResourceJobGuardImpl guard = new ResourceJobGuardImpl(new ChangeControlClient() {
        @Override
        public boolean isUnderChangeControl(UUID resourceId) {
            asked.add(resourceId);
            if (resourceId.equals(broken)) {
                throw new IllegalStateException("service management not reachable");
            }
            return resourceId.equals(controlled);
        }

        @Override
        public Set<UUID> underChangeControl(Collection<UUID> resourceIds) {
            return resourceIds.stream().filter(this::isUnderChangeControl).collect(Collectors.toSet());
        }
    });

    @AfterEach
    void reset() {
        SecurityContextHolder.clearContext();
        SlmOperatorAccess.configureAgentClients(List.of());
    }

    private static void as(String... authorities) {
        var token = new TestingAuthenticationToken("user", "n/a", AuthorityUtils.createAuthorityList(authorities));
        token.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(token);
    }

    @Test
    void operatorMayInstallOnResourceWithoutChangeControl() {
        as("ROLE_slm-user", "ROLE_slm-operator");
        assertThatCode(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, this.free)))
                .doesNotThrowAnyException();
    }

    @Test
    void operatorIsRefusedOnResourceUnderChangeControl() {
        as("ROLE_slm-user", "ROLE_slm-operator");
        assertThatThrownBy(() -> this.guard.check(
                ResourceOperation.of(ResourceJobKind.CLUSTER_CREATE, this.free, this.controlled)))
                .isInstanceOf(ResourceUnderChangeControlException.class)
                .hasMessageContaining(this.controlled.toString());
    }

    private boolean needsApproval(ResourceJobKind kind, UUID... resourceIds) {
        return this.guard.needsApproval(ResourceOperation.of(kind, resourceIds));
    }

    @Test
    void jobsUnderChangeControlNeedApprovalAlsoForAdmins() {
        as("ROLE_slm-user", "ROLE_slm-operator");
        assertThat(needsApproval(ResourceJobKind.CLUSTER_CREATE, this.free, this.controlled)).isTrue();
        assertThat(needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.free)).isFalse();
        as("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-admin");
        assertThat(needsApproval(ResourceJobKind.FIRMWARE_UPDATE, this.controlled)).isTrue();
    }

    @Test
    void agentsMayRequestOnlyJobsThatNeedApproval() {
        as("ROLE_slm-user", "ROLE_slm-agent");
        assertThat(needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.controlled)).isTrue();
        assertThatThrownBy(() -> needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.free))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL,
                this.controlled))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void devicesAndPersonsWithoutOperatorRoleRequestNothing() {
        as("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-device");
        assertThatThrownBy(() -> needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.controlled))
                .isInstanceOf(AccessDeniedException.class);
        as("ROLE_slm-user", "ROLE_slm-agent", "ROLE_slm-device");
        assertThatThrownBy(() -> needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.controlled))
                .isInstanceOf(AccessDeniedException.class);
        as("ROLE_slm-user");
        assertThatThrownBy(() -> needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.controlled))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(this.asked).isEmpty();
    }

    @Test
    void nothingStartsWhileTheChangeControlSettingIsUnknown() {
        as("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-admin");
        assertThatThrownBy(() -> needsApproval(ResourceJobKind.CAPABILITY_INSTALL, this.broken))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void adminPassesChangeControl() {
        as("ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-admin");
        assertThatCode(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.FIRMWARE_UPDATE, this.controlled)))
                .doesNotThrowAnyException();
    }

    @Test
    void unansweredChangeControlCountsAsUnderChangeControl() {
        as("ROLE_slm-user", "ROLE_slm-operator");
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_UNINSTALL, this.broken)))
                .isInstanceOf(ResourceUnderChangeControlException.class);
    }

    @Test
    void readOnlyJobsIgnoreChangeControl() {
        as("ROLE_slm-user", "ROLE_slm-operator");
        assertThatCode(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.PROFILER, this.controlled)))
                .doesNotThrowAnyException();
        assertThat(this.asked).isEmpty();
    }

    @Test
    void personsWithoutOperatorRoleAreRefused() {
        as("ROLE_slm-user");
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.DISCOVERY)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, this.free)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentsAndDevicesAreRefusedEvenAsAdmin() {
        as("ROLE_slm-operator", "ROLE_slm-admin", "ROLE_slm-agent");
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, this.free)))
                .isInstanceOf(AccessDeniedException.class);
        as("ROLE_slm-operator", "ROLE_slm-device");
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.PROFILER)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void tokensOfAgentClientsAreRefused() {
        SlmOperatorAccess.configureAgentClients(List.of("mcp-server"));
        var jwt = Jwt.withTokenValue("t").header("alg", "none").claim("azp", "mcp-server").subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_slm-operator")));
        assertThatThrownBy(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.FIRMWARE_UPDATE, this.free)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void apiKeysPassTheRoleCheck() {
        as("API_KEY");
        assertThatCode(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, this.free)))
                .doesNotThrowAnyException();
    }

    @Test
    void internalCallsWithoutAuthenticationPass() {
        assertThatCode(() -> this.guard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, this.controlled)))
                .doesNotThrowAnyException();
    }
}
