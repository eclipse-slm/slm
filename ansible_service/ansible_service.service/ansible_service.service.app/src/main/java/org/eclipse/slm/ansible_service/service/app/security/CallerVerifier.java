package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Verifies that a job is created by an SLM service and decides between user jobs and system jobs.
 *
 * <p>The {@code X-Slm-Service-Authorization} header must carry a valid Keycloak service-account token that
 * <ul>
 *     <li>contains the configured audience,</li>
 *     <li>is a service account by the strong criterion (see {@link #isServiceAccount(Jwt)}),</li>
 *     <li>belongs to an allowed (issuer, client) pair and</li>
 *     <li>has the same issuer as the {@code Authorization} token (tenant binding).</li>
 * </ul>
 * A job is a system job only if the {@code Authorization} token is the very same service account (same issuer and
 * subject) and that service account is a configured system caller. User tokens are never system.
 *
 * <p>Exception messages never contain token contents or claim values.
 */
public class CallerVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(CallerVerifier.class);

    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";
    private static final String BEARER_PREFIX = "Bearer ";

    public static class CallerNotAllowedException extends RuntimeException {
        public CallerNotAllowedException(String message) {
            super(message);
        }
    }

    private final Function<String, JwtDecoder> decoderForToken;
    private final List<ClientRef> allowedCallers;
    private final List<ClientRef> systemCallers;
    private final String audience;

    public CallerVerifier(Function<String, JwtDecoder> decoderForToken, AnsibleServiceProperties.Security security) {
        this(decoderForToken, security.allowedCallers(), security.systemCallers(), security.audience());
    }

    public CallerVerifier(Function<String, JwtDecoder> decoderForToken, List<ClientRef> allowedCallers,
                          List<ClientRef> systemCallers, String audience) {
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("audience must not be blank");
        }
        this.decoderForToken = Objects.requireNonNull(decoderForToken, "decoderForToken");
        this.allowedCallers = allowedCallers == null ? List.of() : List.copyOf(allowedCallers);
        this.systemCallers = systemCallers == null ? List.of() : List.copyOf(systemCallers);
        this.audience = audience;
    }

    /**
     * @param authorization              the already validated token of the {@code Authorization} header
     * @param serviceAuthorizationHeader raw value of the {@code X-Slm-Service-Authorization} header
     * @throws CallerNotAllowedException if the caller is not an allowed SLM service or the tokens do not belong together
     */
    public JobIdentity verify(Jwt authorization, String serviceAuthorizationHeader) {
        if (authorization == null) {
            throw new CallerNotAllowedException("Missing authorization");
        }
        var serviceToken = decodeServiceToken(serviceAuthorizationHeader);

        if (!hasAudience(serviceToken, this.audience)) {
            throw new CallerNotAllowedException("Service authorization has wrong audience");
        }
        if (!isServiceAccount(serviceToken)) {
            throw new CallerNotAllowedException("Service authorization is not a service account");
        }
        var serviceIssuer = serviceToken.getClaimAsString("iss");
        var callerClient = serviceToken.getClaimAsString("azp");
        if (this.allowedCallers.stream().noneMatch(ref -> ref.matches(serviceIssuer, callerClient))) {
            throw new CallerNotAllowedException("Caller is not allowed to create jobs");
        }

        var issuer = authorization.getClaimAsString("iss");
        if (!Issuers.same(serviceIssuer, issuer)) {
            throw new CallerNotAllowedException("Service authorization and authorization have different issuers");
        }
        if (Issuers.normalize(issuer).length() > AnsibleJobEntity.OWNER_ISSUER_MAX_LENGTH) {
            throw new CallerNotAllowedException("Authorization issuer is too long");
        }
        var subject = authorization.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new CallerNotAllowedException("Authorization has no subject");
        }
        if (subject.length() > AnsibleJobEntity.OWNER_MAX_LENGTH) {
            throw new CallerNotAllowedException("Authorization subject is too long");
        }

        var system = isServiceAccount(authorization)
                && isSystemCaller(issuer, authorization.getClaimAsString("azp"))
                && subject.equals(serviceToken.getSubject());
        return new JobIdentity(subject, Issuers.normalize(issuer), authorization.getTokenValue(), system);
    }

    private Jwt decodeServiceToken(String header) {
        if (header == null || header.length() <= BEARER_PREFIX.length()
                || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            throw new CallerNotAllowedException("Missing service authorization");
        }
        var tokenValue = header.substring(BEARER_PREFIX.length()).trim();
        if (tokenValue.isEmpty()) {
            throw new CallerNotAllowedException("Missing service authorization");
        }
        try {
            var token = this.decoderForToken.apply(tokenValue).decode(tokenValue);
            if (token == null) {
                throw new IllegalStateException("decoder returned null");
            }
            return token;
        } catch (Exception e) {
            // Only the exception class: messages of decoders may echo token parts.
            LOG.debug("Service authorization could not be decoded ({})", e.getClass().getName());
            throw new CallerNotAllowedException("Invalid service authorization");
        }
    }

    private boolean isSystemCaller(String issuer, String clientId) {
        return this.systemCallers.stream().anyMatch(ref -> ref.matches(issuer, clientId));
    }

    private static boolean hasAudience(Jwt jwt, String audience) {
        try {
            var aud = jwt.getAudience();
            return aud != null && aud.contains(audience);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Strong Keycloak service-account criterion: {@code preferred_username} is exactly
     * {@code "service-account-" + azp} (Keycloak lower-cases usernames) and the {@code client_id} claim (Keycloak
     * &gt;= 26; older versions: {@code clientId}) equals {@code azp}. A user token can neither carry such a
     * username nor the client id claim of the client-credentials grant.
     */
    static boolean isServiceAccount(Jwt jwt) {
        var azp = jwt.getClaimAsString("azp");
        var username = jwt.getClaimAsString("preferred_username");
        if (azp == null || azp.isBlank() || username == null) {
            return false;
        }
        var expectedUsername = (SERVICE_ACCOUNT_PREFIX + azp).toLowerCase(Locale.ROOT);
        if (!username.toLowerCase(Locale.ROOT).equals(expectedUsername)) {
            return false;
        }
        var clientId = jwt.hasClaim("client_id") ? jwt.getClaimAsString("client_id") : jwt.getClaimAsString("clientId");
        return azp.equals(clientId);
    }
}
