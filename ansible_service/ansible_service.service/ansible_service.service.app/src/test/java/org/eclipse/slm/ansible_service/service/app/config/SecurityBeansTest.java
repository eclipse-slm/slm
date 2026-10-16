package org.eclipse.slm.ansible_service.service.app.config;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class SecurityBeansTest {

    private static final String ISSUER_A = "https://kc/realms/a";
    private static final String ISSUER_B = "https://kc/realms/b";

    private final List<String> created = new ArrayList<>();

    private final Function<String, JwtDecoder> factory = issuer -> {
        created.add(issuer);
        return mock(JwtDecoder.class);
    };

    private static String token(String issuer) {
        var claims = new JWTClaimsSet.Builder().subject("svc");
        if (issuer != null) {
            claims.issuer(issuer);
        }
        return new PlainJWT(claims.build()).serialize();
    }

    private Function<String, JwtDecoder> decoders(ClientRef... allowed) {
        return SecurityBeans.serviceTokenDecoders(List.of(allowed), factory);
    }

    @Test
    void callerVerifierFailsFastWithoutSecuritySection() {
        var properties = new AnsibleServiceProperties(null, null, null);

        assertThatThrownBy(() -> new SecurityBeans().callerVerifier(properties))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.security must be configured");
    }

    @Test
    void jobAccessGuardFailsFastWithoutSecuritySection() {
        var properties = new AnsibleServiceProperties(null, null, null);

        assertThatThrownBy(() -> new SecurityBeans().jobAccessGuard(properties))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.security must be configured");
    }

    @Test
    void allowedIssuerGetsDecoderOfThatIssuer() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"));

        assertThat(fn.apply(token(ISSUER_A))).isNotNull();
        assertThat(created).containsExactly(ISSUER_A);
    }

    @Test
    void decoderIsCachedPerIssuer() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"), new ClientRef(ISSUER_B, "sm"));

        var first = fn.apply(token(ISSUER_A));
        var second = fn.apply(token(ISSUER_A));
        var other = fn.apply(token(ISSUER_B));

        assertThat(second).isSameAs(first);
        assertThat(other).isNotSameAs(first);
        assertThat(created).containsExactly(ISSUER_A, ISSUER_B);
    }

    @Test
    void issuerNotInAllowedCallersIsRejectedWithoutDiscovery() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"));

        assertThatThrownBy(() -> fn.apply(token(ISSUER_B))).isInstanceOf(JwtException.class);
        assertThat(created).isEmpty();
    }

    @Test
    void issuerWithTrailingSlashMatchesAllowedIssuer() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"));

        assertThat(fn.apply(token(ISSUER_A + "/"))).isNotNull();
        // the decoder validates the exact issuer string of the token
        assertThat(created).containsExactly(ISSUER_A + "/");
    }

    @Test
    void tokenWithoutIssuerIsRejected() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"));

        assertThatThrownBy(() -> fn.apply(token(null))).isInstanceOf(JwtException.class);
        assertThat(created).isEmpty();
    }

    @Test
    void unparseableTokenIsRejectedWithoutEchoingIt() {
        var fn = decoders(new ClientRef(ISSUER_A, "rm"));

        assertThatThrownBy(() -> fn.apply("not-a-jwt-secret"))
                .isInstanceOf(JwtException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        assertThat(created).isEmpty();
    }

    @Test
    void noAllowedCallersRejectsEverything() {
        var fn = SecurityBeans.serviceTokenDecoders(List.of(), factory);

        assertThatThrownBy(() -> fn.apply(token(ISSUER_A))).isInstanceOf(JwtException.class);
    }

    @Test
    void failingDecoderCreationIsNotCachedAndHidesMessage() {
        var calls = new int[1];
        Function<String, JwtDecoder> failingOnce = issuer -> {
            if (calls[0]++ == 0) {
                throw new IllegalStateException("discovery failed for secret-token");
            }
            return mock(JwtDecoder.class);
        };
        var fn = SecurityBeans.serviceTokenDecoders(List.of(new ClientRef(ISSUER_A, "rm")), failingOnce);

        assertThatThrownBy(() -> fn.apply(token(ISSUER_A)))
                .isInstanceOf(JwtException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        assertThat(fn.apply(token(ISSUER_A))).isNotNull();
        assertThat(calls[0]).isEqualTo(2);
    }
}
