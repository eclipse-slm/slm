package org.eclipse.slm.ansible_service.service.app.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallerVerifierTest {

    private static Jwt jwt(String azp, String username, String sub) {
        return Jwt.withTokenValue("t-" + sub).header("alg", "none")
                .claims(c -> c.putAll(Map.of("azp", azp, "preferred_username", username, "sub", sub)))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    private final Jwt serviceToken = jwt("resource-management", "service-account-resource-management", "svc-rm");
    private final JwtDecoder decoder = token -> {
        if (token.equals("good")) return serviceToken;
        throw new JwtException("bad");
    };

    private final CallerVerifier verifier = new CallerVerifier(token -> decoder,
            List.of("resource-management", "service-management"), List.of("resource-management"));

    @Test
    void userJobWhenCallerIsAllowedService() {
        var user = jwt("ui", "alice", "user-alice");

        var identity = verifier.verify(user, "Bearer good");

        assertThat(identity.subject()).isEqualTo("user-alice");
        assertThat(identity.system()).isFalse();
        assertThat(identity.bearerToken()).isEqualTo("t-user-alice");
    }

    @Test
    void systemJobWhenAuthorizationIsServiceAccountOfSystemClient() {
        var identity = verifier.verify(serviceToken, "Bearer good");

        assertThat(identity.system()).isTrue();
        assertThat(identity.subject()).isEqualTo("svc-rm");
    }

    @Test
    void rejectsMissingOrInvalidServiceToken() {
        var user = jwt("ui", "alice", "user-alice");

        assertThatThrownBy(() -> verifier.verify(user, null)).isInstanceOf(CallerVerifier.CallerNotAllowedException.class);
        assertThatThrownBy(() -> verifier.verify(user, "Bearer bad")).isInstanceOf(CallerVerifier.CallerNotAllowedException.class);
    }

    @Test
    void rejectsServiceTokenOfUnknownClient() {
        var other = jwt("ui", "service-account-ui", "svc-ui");
        var v = new CallerVerifier(token -> t -> other, List.of("resource-management"), List.of());

        assertThatThrownBy(() -> v.verify(jwt("ui", "alice", "a"), "Bearer x"))
                .isInstanceOf(CallerVerifier.CallerNotAllowedException.class);
    }

    @Test
    void jobIdentityToStringRedactsToken() {
        var text = new JobIdentity("alice", "secret-token-value", false).toString();

        assertThat(text).doesNotContain("secret-token-value").contains("****").contains("alice");
    }
}
