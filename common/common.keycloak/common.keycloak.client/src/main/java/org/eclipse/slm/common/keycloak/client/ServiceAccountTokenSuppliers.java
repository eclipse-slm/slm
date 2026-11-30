package org.eclipse.slm.common.keycloak.client;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.net.ssl.SSLException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Service-account token suppliers per issuer (tenant/realm): {@code apply(issuer)} returns the cached
 * {@link ServiceAccountTokenSupplier} of the realm with that issuer. An issuer that is not configured fails with an
 * {@link IllegalStateException} (no fallback to another realm); nothing is cached for it, so unknown issuers cannot
 * grow the cache. Thread-safe. Intentionally not a Spring component: consuming services declare their own bean.
 */
public class ServiceAccountTokenSuppliers implements Function<String, Supplier<String>> {

    private final Predicate<String> knownIssuer;
    private final Function<String, Supplier<JwtAuthenticationToken>> tokenSourceForIssuer;
    private final Clock clock;
    private final Map<String, ServiceAccountTokenSupplier> suppliers = new ConcurrentHashMap<>();

    public ServiceAccountTokenSuppliers(KeycloakServiceClient keycloakServiceClient) {
        this(keycloakServiceClient::knowsIssuer, issuer -> () -> {
            try {
                return keycloakServiceClient.getJwtAuthentication(issuer);
            } catch (SSLException e) {
                throw new IllegalStateException("Failed to initialise TLS for service account token request");
            }
        }, Clock.systemUTC());
    }

    public ServiceAccountTokenSuppliers(Predicate<String> knownIssuer,
                                        Function<String, Supplier<JwtAuthenticationToken>> tokenSourceForIssuer,
                                        Clock clock) {
        this.knownIssuer = knownIssuer;
        this.tokenSourceForIssuer = tokenSourceForIssuer;
        this.clock = clock;
    }

    @Override
    public Supplier<String> apply(String issuer) {
        var key = issuer == null ? "" : issuer.trim();
        if (key.endsWith("/")) {
            key = key.substring(0, key.length() - 1);
        }
        if (key.isEmpty() || !knownIssuer.test(key)) {
            // the issuer is not echoed: it originates from an (unverified) token
            throw new IllegalStateException("No service account configured for the issuer");
        }
        return suppliers.computeIfAbsent(key,
                k -> new ServiceAccountTokenSupplier(tokenSourceForIssuer.apply(k), clock));
    }
}
