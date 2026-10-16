package org.eclipse.slm.common.keycloak.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.net.ssl.SSLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * Supplies the raw access token of the service account (client credentials grant) and caches it
 * until {@value #REFRESH_MARGIN_SECONDS} seconds before it expires. Thread-safe: concurrent callers
 * trigger a single fetch. Failures are not cached; exception messages and logs never contain the
 * token or client credentials.
 * <p>
 * Intentionally not a Spring component: consuming services declare their own bean
 * (named {@code serviceAccountTokenSupplier}).
 */
public class ServiceAccountTokenSupplier implements Supplier<String> {

    static final long REFRESH_MARGIN_SECONDS = 30;
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(REFRESH_MARGIN_SECONDS);
    private static final Logger LOG = LoggerFactory.getLogger(ServiceAccountTokenSupplier.class);

    private final Supplier<JwtAuthenticationToken> tokenSource;
    private final Clock clock;

    private final Object lock = new Object();
    private String cachedToken;
    private Instant refreshAt;

    public ServiceAccountTokenSupplier(KeycloakServiceClient keycloakServiceClient) {
        this(() -> {
            try {
                return keycloakServiceClient.getJwtAuthentication();
            } catch (SSLException e) {
                throw new IllegalStateException("Failed to initialise TLS for service account token request");
            }
        }, Clock.systemUTC());
    }

    public ServiceAccountTokenSupplier(Supplier<JwtAuthenticationToken> tokenSource, Clock clock) {
        this.tokenSource = tokenSource;
        this.clock = clock;
    }

    @Override
    public String get() {
        synchronized (lock) {
            if (cachedToken != null && clock.instant().isBefore(refreshAt)) {
                return cachedToken;
            }
            cachedToken = null;
            refreshAt = null;

            JwtAuthenticationToken auth;
            try {
                auth = tokenSource.get();
            } catch (RuntimeException e) {
                // deliberately no cause / message: they could contain request data
                LOG.warn("Fetching service account token failed ({})", e.getClass().getSimpleName());
                throw new IllegalStateException(
                        "Fetching service account token failed (" + e.getClass().getSimpleName() + ")");
            }
            if (auth == null || auth.getToken() == null) {
                throw new IllegalStateException("Fetching service account token failed (no token returned)");
            }
            Jwt jwt = auth.getToken();
            String value = jwt.getTokenValue();
            Instant exp = jwt.getExpiresAt();
            if (exp != null) {
                Instant refresh = exp.minus(REFRESH_MARGIN);
                if (clock.instant().isBefore(refresh)) {
                    cachedToken = value;
                    refreshAt = refresh;
                }
            }
            return value;
        }
    }
}
