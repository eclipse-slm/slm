package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallerVerifierTest {

    private static final String ISSUER = "https://kc.example/realms/tenant-a";
    private static final String OTHER_ISSUER = "https://kc.example/realms/tenant-b";
    private static final String AUDIENCE = "ansible-service";

    /** Base claims of a Keycloak service-account token for {@code clientId} in {@link #ISSUER}. */
    private static Map<String, Object> serviceClaims(String clientId) {
        var claims = new HashMap<String, Object>();
        claims.put("iss", ISSUER);
        claims.put("azp", clientId);
        claims.put("client_id", clientId);
        claims.put("preferred_username", "service-account-" + clientId);
        claims.put("sub", "svc-" + clientId);
        claims.put("aud", List.of(AUDIENCE, "account"));
        return claims;
    }

    private static Map<String, Object> userClaims(String sub) {
        var claims = new HashMap<String, Object>();
        claims.put("iss", ISSUER);
        claims.put("azp", "ui");
        claims.put("preferred_username", "alice");
        claims.put("sub", sub);
        claims.put("aud", List.of("account"));
        return claims;
    }

    private static Jwt jwt(String tokenValue, Map<String, Object> claims) {
        return Jwt.withTokenValue(tokenValue).header("alg", "none")
                .claims(c -> c.putAll(claims))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    private static Jwt service(String clientId) {
        return jwt("svc-token-" + clientId, serviceClaims(clientId));
    }

    private static Jwt service(String clientId, Consumer<Map<String, Object>> modifier) {
        var claims = serviceClaims(clientId);
        modifier.accept(claims);
        return jwt("svc-token-" + clientId, claims);
    }

    private static Jwt user() {
        return jwt("user-token", userClaims("user-alice"));
    }

    private static Jwt user(Consumer<Map<String, Object>> modifier) {
        var claims = userClaims("user-alice");
        modifier.accept(claims);
        return jwt("user-token", claims);
    }

    private static final List<ClientRef> ALLOWED = List.of(
            new ClientRef(ISSUER, "resource-management"), new ClientRef(ISSUER + "/", "service-management"));
    private static final List<ClientRef> SYSTEM = List.of(new ClientRef(ISSUER, "resource-management"));

    /** Verifier whose decoder returns {@code serviceToken} for the header value "good". */
    private static CallerVerifier verifier(Jwt serviceToken) {
        JwtDecoder decoder = token -> {
            if (token.equals("good")) return serviceToken;
            throw new JwtException("bad signature for " + token);
        };
        return new CallerVerifier(token -> decoder, ALLOWED, SYSTEM, AUDIENCE);
    }

    private static void assertRejected(CallerVerifier v, Jwt authorization, String header) {
        assertThatThrownBy(() -> v.verify(authorization, header))
                .isInstanceOf(CallerVerifier.CallerNotAllowedException.class);
    }

    // --- accepted cases ---

    @Test
    void userJobWhenCallerIsAllowedService() {
        var identity = verifier(service("resource-management")).verify(user(), "Bearer good");

        assertThat(identity.subject()).isEqualTo("user-alice");
        assertThat(identity.issuer()).isEqualTo(ISSUER);
        assertThat(identity.system()).isFalse();
        assertThat(identity.bearerToken()).isEqualTo("user-token");
    }

    @Test
    void systemJobWhenSameSystemServiceAccountInBothHeaders() {
        var svc = service("resource-management");

        var identity = verifier(svc).verify(svc, "Bearer good");

        assertThat(identity.system()).isTrue();
        assertThat(identity.subject()).isEqualTo("svc-resource-management");
        assertThat(identity.issuer()).isEqualTo(ISSUER);
        assertThat(identity.bearerToken()).isEqualTo("svc-token-resource-management");
    }

    @Test
    void lowercaseBearerSchemeAccepted() {
        var identity = verifier(service("resource-management")).verify(user(), "bearer good");

        assertThat(identity.subject()).isEqualTo("user-alice");
    }

    @Test
    void allowedCallerConfiguredWithTrailingSlashIssuerAccepted() {
        var identity = verifier(service("service-management")).verify(user(), "Bearer good");

        assertThat(identity.system()).isFalse();
    }

    @Test
    void legacyClientIdClaimAccepted() {
        var svc = service("resource-management", c -> {
            c.remove("client_id");
            c.put("clientId", "resource-management");
        });

        assertThat(verifier(svc).verify(user(), "Bearer good").subject()).isEqualTo("user-alice");
    }

    @Test
    void issuerWithTrailingSlashInTokenAccepted() {
        var svc = service("resource-management", c -> c.put("iss", ISSUER + "/"));

        var identity = verifier(svc).verify(user(), "Bearer good");

        assertThat(identity.issuer()).isEqualTo(ISSUER);
    }

    @Test
    void constructsFromSecurityProperties() {
        var svc = service("resource-management");
        var security = new AnsibleServiceProperties.Security(ALLOWED, SYSTEM, "slm-admin", AUDIENCE, List.of());
        var v = new CallerVerifier(token -> t -> svc, security);

        assertThat(v.verify(svc, "Bearer x").system()).isTrue();
    }

    // --- header format ---

    @Test
    void rejectsMissingMalformedOrInvalidServiceHeader() {
        var v = verifier(service("resource-management"));

        assertRejected(v, user(), null);
        assertRejected(v, user(), "");
        assertRejected(v, user(), "Bearer ");
        assertRejected(v, user(), "Bearer    ");
        assertRejected(v, user(), "Basic good");
        assertRejected(v, user(), "Bearergood");
        assertRejected(v, user(), "Bearer bad");
    }

    @Test
    void decodeFailureMessageDoesNotLeakToken() {
        var v = verifier(service("resource-management"));

        assertThatThrownBy(() -> v.verify(user(), "Bearer secret-garbage-token"))
                .isInstanceOf(CallerVerifier.CallerNotAllowedException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-garbage-token"))
                .hasNoCause();
    }

    // --- service token criteria ---

    @Test
    void rejectsUserTokenWithAllowedAzpInServiceHeader() {
        var fake = jwt("u", Map.of("iss", ISSUER, "azp", "resource-management", "client_id", "resource-management",
                "preferred_username", "alice", "sub", "user-alice", "aud", List.of(AUDIENCE)));

        assertRejected(verifier(fake), user(), "Bearer good");
    }

    @Test
    void rejectsServiceAccountUsernameWithoutClientIdClaim() {
        var svc = service("resource-management", c -> c.remove("client_id"));

        assertRejected(verifier(svc), user(), "Bearer good");
    }

    @Test
    void rejectsClientIdClaimDifferentFromAzp() {
        var svc = service("resource-management", c -> c.put("client_id", "other"));

        assertRejected(verifier(svc), user(), "Bearer good");
    }

    @Test
    void rejectsUsernameWithServiceAccountPrefixButNotExact() {
        var svc = service("resource-management",
                c -> c.put("preferred_username", "service-account-resource-management-evil"));

        assertRejected(verifier(svc), user(), "Bearer good");
    }

    @Test
    void rejectsServiceTokenWithWrongAudience() {
        var svc = service("resource-management", c -> c.put("aud", List.of("account")));

        assertRejected(verifier(svc), user(), "Bearer good");
    }

    @Test
    void rejectsServiceTokenWithoutAudience() {
        var svc = service("resource-management", c -> c.remove("aud"));

        assertRejected(verifier(svc), user(), "Bearer good");
    }

    @Test
    void acceptsSingleStringAudience() {
        var svc = service("resource-management", c -> c.put("aud", AUDIENCE));

        assertThat(verifier(svc).verify(user(), "Bearer good").subject()).isEqualTo("user-alice");
    }

    @Test
    void rejectsServiceTokenOfUnknownClient() {
        var svc = service("evil-client-xyz");

        assertThatThrownBy(() -> verifier(svc).verify(user(), "Bearer good"))
                .isInstanceOf(CallerVerifier.CallerNotAllowedException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("evil-client-xyz"));
    }

    @Test
    void rejectsAllowedClientFromNonConfiguredIssuer() {
        var svc = service("resource-management", c -> c.put("iss", OTHER_ISSUER));
        var userOfOtherIssuer = user(c -> c.put("iss", OTHER_ISSUER));

        assertRejected(verifier(svc), userOfOtherIssuer, "Bearer good");
    }

    // --- binding of both headers ---

    @Test
    void rejectsDifferentIssuersBetweenHeaders() {
        var userOfOtherIssuer = user(c -> c.put("iss", OTHER_ISSUER));

        assertRejected(verifier(service("resource-management")), userOfOtherIssuer, "Bearer good");
    }

    @Test
    void rejectsAuthorizationWithoutIssuer() {
        var noIssuer = user(c -> c.remove("iss"));

        assertRejected(verifier(service("resource-management")), noIssuer, "Bearer good");
    }

    @Test
    void rejectsAuthorizationWithoutSubject() {
        var noSub = user(c -> c.remove("sub"));
        var blankSub = user(c -> c.put("sub", " "));

        assertRejected(verifier(service("resource-management")), noSub, "Bearer good");
        assertRejected(verifier(service("resource-management")), blankSub, "Bearer good");
    }

    @Test
    void rejectsSubjectOrIssuerLongerThanStorable() {
        var longSub = user(c -> c.put("sub", "s".repeat(AnsibleJobEntity.OWNER_MAX_LENGTH + 1)));
        var v = verifier(service("resource-management"));

        assertRejected(v, longSub, "Bearer good");
        assertThat(v.verify(user(c -> c.put("sub", "s".repeat(AnsibleJobEntity.OWNER_MAX_LENGTH))), "Bearer good")
                .subject()).hasSize(AnsibleJobEntity.OWNER_MAX_LENGTH);

        var longIssuer = ISSUER + "x".repeat(AnsibleJobEntity.OWNER_ISSUER_MAX_LENGTH);
        var svcLong = service("resource-management", c -> c.put("iss", longIssuer));
        var vLong = new CallerVerifier(token -> t -> svcLong, List.of(new ClientRef(longIssuer, "resource-management")),
                List.of(), AUDIENCE);
        assertRejected(vLong, user(c -> c.put("iss", longIssuer)), "Bearer x");
    }

    @Test
    void rejectsNullAuthorization() {
        assertRejected(verifier(service("resource-management")), null, "Bearer good");
    }

    // --- system classification ---

    @Test
    void serviceAccountOfNonSystemClientIsNotSystem() {
        var svc = service("service-management");

        var identity = verifier(svc).verify(svc, "Bearer good");

        assertThat(identity.system()).isFalse();
        assertThat(identity.subject()).isEqualTo("svc-service-management");
    }

    @Test
    void userTokenIsNeverSystem() {
        var userWithSystemAzp = user(c -> c.put("azp", "resource-management"));

        assertThat(verifier(service("resource-management")).verify(userWithSystemAzp, "Bearer good").system()).isFalse();
    }

    @Test
    void userTokenMimickingServiceAccountIsNotSystem() {
        // username looks like the service account, but no client_id claim -> not a service account
        var mimic = user(c -> {
            c.put("azp", "resource-management");
            c.put("preferred_username", "service-account-resource-management");
        });

        assertThat(verifier(service("resource-management")).verify(mimic, "Bearer good").system()).isFalse();
    }

    @Test
    void systemOnlyWhenSameServiceAccountInBothHeaders() {
        // Authorization: system service account resource-management; service header: service-management
        var rm = service("resource-management");
        var sm = service("service-management");

        assertThat(verifier(sm).verify(rm, "Bearer good").system()).isFalse();
    }

    @Test
    void systemRequiresSameSubjectInBothHeaders() {
        var rm = service("resource-management");
        var rmOtherSub = service("resource-management", c -> c.put("sub", "svc-other"));

        assertThat(verifier(rmOtherSub).verify(rm, "Bearer good").system()).isFalse();
    }

    @Test
    void jobIdentityToStringRedactsToken() {
        var text = new JobIdentity("alice", ISSUER, "secret-token-value", false).toString();

        assertThat(text).doesNotContain("secret-token-value").contains("****").contains("alice").contains(ISSUER);
    }
}
