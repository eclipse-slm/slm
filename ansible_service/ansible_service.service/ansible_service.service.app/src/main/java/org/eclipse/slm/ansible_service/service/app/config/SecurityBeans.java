package org.eclipse.slm.ansible_service.service.app.config;

import com.nimbusds.jwt.JWTParser;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.ansible_service.service.app.security.Issuers;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.eclipse.slm.common.utils.keycloak.CustomJwtDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Configuration
public class SecurityBeans {

    private static final Logger LOG = LoggerFactory.getLogger(SecurityBeans.class);

    @Bean
    public CallerVerifier callerVerifier(AnsibleServiceProperties properties) {
        var security = properties.requireSecurity();
        return new CallerVerifier(serviceTokenDecoders(security.allowedCallers(), CustomJwtDecoder::fromIssuer), security);
    }

    @Bean
    public JobAccessGuard jobAccessGuard(AnsibleServiceProperties properties) {
        return new JobAccessGuard(properties.requireSecurity().adminRole());
    }

    /**
     * Selects the decoder for a service-account token by its (unverified) {@code iss} claim. Only issuers of
     * {@code security.allowed-callers} are accepted; any other issuer is rejected before OIDC discovery happens.
     * Decoders are created with the project decoder (same as the resource server) and cached per issuer; a failed
     * creation (e.g. discovery not reachable) is not cached. Exceptions never carry token contents or messages of the
     * underlying failure.
     */
    static Function<String, JwtDecoder> serviceTokenDecoders(List<ClientRef> allowedCallers,
                                                             Function<String, JwtDecoder> decoderFactory) {
        Objects.requireNonNull(decoderFactory, "decoderFactory");
        Set<String> allowedIssuers = (allowedCallers == null ? List.<ClientRef>of() : allowedCallers).stream()
                .map(ClientRef::issuer)
                .collect(Collectors.toUnmodifiableSet());
        Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();
        return token -> {
            var issuer = issuerOf(token);
            if (issuer == null || issuer.isBlank() || !allowedIssuers.contains(Issuers.normalize(issuer))) {
                throw new JwtException("Issuer of service authorization is not allowed");
            }
            var cached = decoders.get(issuer);
            if (cached != null) {
                return cached;
            }
            // discovery outside of computeIfAbsent: a slow or failing issuer must not block the map
            JwtDecoder created;
            try {
                created = decoderFactory.apply(issuer);
            } catch (RuntimeException e) {
                LOG.debug("Creating decoder for service authorization failed ({})", e.getClass().getName());
                throw new JwtException("Decoder for service authorization not available");
            }
            if (created == null) {
                throw new JwtException("Decoder for service authorization not available");
            }
            var existing = decoders.putIfAbsent(issuer, created);
            return existing != null ? existing : created;
        };
    }

    private static String issuerOf(String token) {
        try {
            return JWTParser.parse(token).getJWTClaimsSet().getIssuer();
        } catch (Exception e) {
            LOG.debug("Service authorization could not be parsed ({})", e.getClass().getName());
            throw new JwtException("Unparseable service authorization");
        }
    }
}
