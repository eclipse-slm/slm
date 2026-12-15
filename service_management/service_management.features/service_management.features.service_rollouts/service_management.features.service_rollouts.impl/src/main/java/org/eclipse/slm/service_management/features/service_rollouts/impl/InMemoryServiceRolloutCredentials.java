package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Default {@link ServiceRolloutCredentials}: the creator's JWT is kept in memory only (never stored in the database or
 * logged) and used until shortly before it expires. The executor discards it as soon as the rollout ends or has been
 * paused for too long; a resume stores the token of the resume request. After a restart of the service management or once the token
 * expired, the rollout pauses and continues when its creator resumes it (with a new token). Like the running service
 * jobs ({@code ServiceJobRegistry}), this assumes a single replica of the service management.
 */
@Component
public class InMemoryServiceRolloutCredentials implements ServiceRolloutCredentials {

    private final Map<UUID, JwtAuthenticationToken> tokens = new ConcurrentHashMap<>();

    private final Duration minRemainingValidity;

    private final Clock clock;

    @Autowired
    public InMemoryServiceRolloutCredentials(
            @Value("${service-management.rollouts.min-token-validity-seconds:120}") long minRemainingValiditySeconds) {
        this(Duration.ofSeconds(minRemainingValiditySeconds), Clock.systemUTC());
    }

    InMemoryServiceRolloutCredentials(Duration minRemainingValidity, Clock clock) {
        this.minRemainingValidity = minRemainingValidity;
        this.clock = clock;
    }

    @Override
    public void store(UUID serviceRolloutId, JwtAuthenticationToken jwtAuthenticationToken) {
        this.tokens.put(serviceRolloutId, jwtAuthenticationToken);
    }

    @Override
    public Optional<JwtAuthenticationToken> get(UUID serviceRolloutId) {
        var token = this.tokens.get(serviceRolloutId);
        if (token == null) {
            return Optional.empty();
        }
        var expiresAt = token.getToken().getExpiresAt();
        if (expiresAt != null && expiresAt.minus(this.minRemainingValidity).isBefore(this.clock.instant())) {
            this.tokens.remove(serviceRolloutId, token);
            return Optional.empty();
        }
        return Optional.of(token);
    }

    @Override
    public void discard(UUID serviceRolloutId) {
        this.tokens.remove(serviceRolloutId);
    }
}
