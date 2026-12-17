package org.eclipse.slm.resource_management.common.access;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OwnerGroupCheckTest {

    private static JwtAuthenticationToken token(Map<String, Object> claims, String... authorities) {
        var builder = Jwt.withTokenValue("token").header("alg", "none").subject("user-1");
        claims.forEach(builder::claim);
        return new JwtAuthenticationToken(builder.build(),
                List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    void memberMayAssignOwnGroup() {
        var jwt = token(Map.of("groups", List.of("/users/user-1", "/userGroups/team-a")));

        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/userGroups/team-a")).doesNotThrowAnyException();
        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/users/user-1")).doesNotThrowAnyException();
    }

    @Test
    void foreignGroupIsForbidden() {
        var jwt = token(Map.of("groups", List.of("/users/user-1")));

        assertThatThrownBy(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/users/user-2"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void tokenWithoutGroupsClaimMayAssignNoGroup() {
        var jwt = token(Map.of("preferred_username", "user"));

        assertThat(OwnerGroupCheck.mayAssignOwnerGroup(jwt, "/users/user-1")).isFalse();
    }

    @Test
    void groupNameWithoutPathDoesNotMatch() {
        var jwt = token(Map.of("groups", List.of("team-a")));

        assertThat(OwnerGroupCheck.mayAssignOwnerGroup(jwt, "/userGroups/team-a")).isFalse();
    }

    @Test
    void adminMayAssignAnyGroup() {
        var jwt = token(Map.of("groups", List.of()), "ROLE_slm-admin");

        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/users/user-2")).doesNotThrowAnyException();
    }

    @Test
    void internalBackendServiceMayAssignAnyGroup() {
        var jwt = token(Map.of("client_id", "service_management",
                "groups", List.of("/backendServices/service_management")));

        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/users/user-2")).doesNotThrowAnyException();
    }

    @Test
    void serviceAccountOfAnAgentIsTreatedLikeAUser() {
        var jwt = token(Map.of("client_id", "agent-monitoring", "groups", List.of("/userGroups/team-a")));

        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/userGroups/team-a")).doesNotThrowAnyException();
        assertThatThrownBy(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "/userGroups/team-b"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void serviceAccountWithoutGroupsMayAssignNoGroup() {
        var jwt = token(Map.of("client_id", "agent-monitoring"));

        assertThat(OwnerGroupCheck.mayAssignOwnerGroup(jwt, "/users/user-2")).isFalse();
    }

    @Test
    void userInABackendServicesLookalikeGroupIsNotABackendService() {
        // no client_id claim: a user token, even with such a group, is not a service account
        var jwt = token(Map.of("groups", List.of("/backendServices/resource_management")));

        assertThat(OwnerGroupCheck.mayAssignOwnerGroup(jwt, "/users/user-2")).isFalse();
    }

    @Test
    void emptyOwnerGroupIsLeftToTheCreateOperation() {
        var jwt = token(Map.of("groups", List.of()));

        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, "")).doesNotThrowAnyException();
        assertThatCode(() -> OwnerGroupCheck.checkOwnerGroup(jwt, null)).doesNotThrowAnyException();
    }
}
