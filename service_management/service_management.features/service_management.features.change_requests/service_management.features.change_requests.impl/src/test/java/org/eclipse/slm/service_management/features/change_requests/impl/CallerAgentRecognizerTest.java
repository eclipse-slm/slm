package org.eclipse.slm.service_management.features.change_requests.impl;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CallerAgentRecognizerTest {

    private final CallerAgentRecognizer recognizer = new CallerAgentRecognizer();

    private static JwtAuthenticationToken token(String username, String... roles) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .claim("preferred_username", username).build();
        return new JwtAuthenticationToken(jwt, java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    void sameNotionOfAgentAsTheChangeRequests() {
        assertThat(recognizer.isAgent(token("alice", "ROLE_slm-admin"))).isFalse();
        assertThat(recognizer.isAgent(token("service-account-ci", "ROLE_slm-admin"))).isTrue();
        assertThat(recognizer.isAgent(token("slm-service-1", "ROLE_slm-device"))).isTrue();
        assertThat(recognizer.isAgent(token("bot", "ROLE_slm-agent"))).isTrue();
        // no token (e.g. an API key): not an agent here; API keys are excluded from approvals separately
        assertThat(recognizer.isAgent(new TestingAuthenticationToken("k", "p", List.of()))).isFalse();
    }
}
