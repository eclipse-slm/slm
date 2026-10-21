package org.eclipse.slm.common.keycloak.client;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceAccountTokenSuppliersTest {

    private static final String A = "https://kc/auth/realms/a";
    private static final String B = "https://kc/auth/realms/b";

    private final AtomicInteger sourceCreations = new AtomicInteger();

    private ServiceAccountTokenSuppliers suppliers() {
        var now = Instant.now();
        return new ServiceAccountTokenSuppliers(Set.of(A, B)::contains, issuer -> {
            sourceCreations.incrementAndGet();
            return () -> new JwtAuthenticationToken(Jwt.withTokenValue("tok-for-" + issuer)
                    .header("alg", "none").claim("sub", "svc").issuedAt(now).expiresAt(now.plusSeconds(300)).build());
        }, Clock.systemUTC());
    }

    @Test
    void eachIssuerGetsItsOwnToken() {
        var suppliers = suppliers();

        assertThat(suppliers.apply(A).get()).isEqualTo("tok-for-" + A);
        assertThat(suppliers.apply(B).get()).isEqualTo("tok-for-" + B);
    }

    @Test
    void supplierIsCachedPerIssuerAndTrailingSlashIsIgnored() {
        var suppliers = suppliers();

        assertThat(suppliers.apply(A)).isSameAs(suppliers.apply(A + "/"));
        assertThat(suppliers.apply(A)).isNotSameAs(suppliers.apply(B));
        assertThat(sourceCreations).hasValue(2);
    }

    @Test
    void unknownIssuerFailsWithoutFallbackAndWithoutCaching() {
        var suppliers = suppliers();

        assertThatThrownBy(() -> suppliers.apply("https://evil/realms/x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("evil");
        assertThatThrownBy(() -> suppliers.apply(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> suppliers.apply(" ")).isInstanceOf(IllegalStateException.class);
        assertThat(sourceCreations).hasValue(0);
    }
}
