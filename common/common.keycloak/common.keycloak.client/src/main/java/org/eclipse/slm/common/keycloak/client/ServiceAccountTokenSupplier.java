package org.eclipse.slm.common.keycloak.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.net.ssl.SSLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Supplies the raw access token of the service account (client credentials grant) and caches it
 * until {@value #REFRESH_MARGIN_SECONDS} seconds before it expires. Thread-safe and single-flight: at most one
 * thread fetches a token at a time. While a thread refreshes a token that is due for refresh but not yet expired,
 * concurrent callers get the still-valid cached token instead of waiting; only if no valid token exists do they
 * wait for the running fetch. If a refresh fails while the cached token is still valid, the cached token is
 * returned (and the next call tries again). Failures are not cached; exception messages and logs never contain the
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

    /** Held while a token is fetched (single flight). */
    private final ReentrantLock fetchLock = new ReentrantLock();
    private volatile CachedToken cached;

    private record CachedToken(String value, Instant refreshAt, Instant expiresAt) {
    }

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
        var current = this.cached;
        if (current != null && clock.instant().isBefore(current.refreshAt())) {
            return current.value();
        }
        if (current != null && clock.instant().isBefore(current.expiresAt())) {
            // due for refresh but still valid: refresh unless another thread already does
            if (!fetchLock.tryLock()) {
                return current.value();
            }
        } else {
            fetchLock.lock();
        }
        try {
            current = this.cached;
            if (current != null && clock.instant().isBefore(current.refreshAt())) {
                return current.value(); // refreshed by another thread meanwhile
            }
            try {
                return fetch();
            } catch (IllegalStateException e) {
                if (current != null && clock.instant().isBefore(current.expiresAt())) {
                    return current.value();
                }
                throw e;
            }
        } finally {
            fetchLock.unlock();
        }
    }

    /** Fetches a new token and caches it if it does not have to be refreshed right away. Called with the lock held. */
    private String fetch() {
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
                this.cached = new CachedToken(value, refresh, exp);
            }
        }
        return value;
    }
}
