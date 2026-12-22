package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderOwnerGroupTest {

    private static JwtAuthenticationToken token(Map<String, Object> claims, String... authorities) {
        var builder = Jwt.withTokenValue("token").header("alg", "none").subject("user-1");
        claims.forEach(builder::claim);
        return new JwtAuthenticationToken(builder.build(),
                List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList());
    }

    private static void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    @Test
    void noOwnerGroupKeepsTheDefault() {
        var jwt = token(Map.of("groups", List.of("/users/user-1")));

        assertThat(OrderOwnerGroup.ownersOf(jwt, null)).isNull();
        assertThat(OrderOwnerGroup.ownersOf(jwt, " ")).isNull();
    }

    @Test
    void memberMayOrderForTheirSharedGroup() {
        var jwt = token(Map.of("groups", List.of("/users/user-1", "/userGroups/team-a")));

        assertThat(OrderOwnerGroup.ownersOf(jwt, "/userGroups/team-a")).containsExactly("/userGroups/team-a");
    }

    @Test
    void nonMemberIsForbidden() {
        var jwt = token(Map.of("groups", List.of("/users/user-1", "/userGroups/team-a")));

        assertStatus(() -> OrderOwnerGroup.ownersOf(jwt, "/userGroups/team-b"), HttpStatus.FORBIDDEN);
    }

    @Test
    void onlySharedGroupPathsAreAccepted() {
        var jwt = token(Map.of("groups", List.of("/users/user-1", "/userGroups/team-a")), "ROLE_slm-admin");

        assertStatus(() -> OrderOwnerGroup.ownersOf(jwt, "/users/user-2"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> OrderOwnerGroup.ownersOf(jwt, "team-a"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> OrderOwnerGroup.ownersOf(jwt, "/userGroups/"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> OrderOwnerGroup.ownersOf(jwt, "/userGroups/team-a/sub"), HttpStatus.BAD_REQUEST);
    }

    @Test
    void adminMayUseAnySharedGroup() {
        var jwt = token(Map.of("groups", List.of()), "ROLE_slm-admin");

        assertThat(OrderOwnerGroup.ownersOf(jwt, "/userGroups/team-b")).containsExactly("/userGroups/team-b");
    }

    @Test
    void backendServiceMayUseAnySharedGroupButOtherServiceAccountsMayNot() {
        var backend = token(Map.of("client_id", "service_management", "groups", List.of("/backendServices/service_management")));
        var agent = token(Map.of("client_id", "agent-1", "groups", List.of("/users/agent-1")));

        assertThat(OrderOwnerGroup.ownersOf(backend, "/userGroups/team-b")).containsExactly("/userGroups/team-b");
        assertStatus(() -> OrderOwnerGroup.ownersOf(agent, "/userGroups/team-b"), HttpStatus.FORBIDDEN);
    }
}
