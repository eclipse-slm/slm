package org.eclipse.slm.ansible_service.service.app.security;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.List;
import java.util.function.Function;

/**
 * Verifies that a job is created by an SLM service: the X-Slm-Service-Authorization header must contain a
 * valid service-account token of an allowed client. Decides between user jobs and system jobs.
 */
public class CallerVerifier {

    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";

    public static class CallerNotAllowedException extends RuntimeException {
        public CallerNotAllowedException(String message) {
            super(message);
        }
    }

    private final Function<String, JwtDecoder> decoderForToken;
    private final List<String> allowedCallerClients;
    private final List<String> systemClients;

    public CallerVerifier(Function<String, JwtDecoder> decoderForToken, List<String> allowedCallerClients,
                          List<String> systemClients) {
        this.decoderForToken = decoderForToken;
        this.allowedCallerClients = allowedCallerClients;
        this.systemClients = systemClients;
    }

    public JobIdentity verify(Jwt authorization, String serviceAuthorizationHeader) {
        if (serviceAuthorizationHeader == null || !serviceAuthorizationHeader.startsWith("Bearer ")) {
            throw new CallerNotAllowedException("Missing service authorization");
        }
        var serviceTokenValue = serviceAuthorizationHeader.substring("Bearer ".length());
        Jwt serviceToken;
        try {
            serviceToken = this.decoderForToken.apply(serviceTokenValue).decode(serviceTokenValue);
        } catch (Exception e) {
            throw new CallerNotAllowedException("Invalid service authorization");
        }
        var callerClient = serviceToken.getClaimAsString("azp");
        if (!isServiceAccount(serviceToken) || !this.allowedCallerClients.contains(callerClient)) {
            throw new CallerNotAllowedException("Caller '" + callerClient + "' is not allowed to create jobs");
        }

        var system = isServiceAccount(authorization)
                && this.systemClients.contains(authorization.getClaimAsString("azp"));
        return new JobIdentity(authorization.getSubject(), authorization.getTokenValue(), system);
    }

    private static boolean isServiceAccount(Jwt jwt) {
        var username = jwt.getClaimAsString("preferred_username");
        return username != null && username.startsWith(SERVICE_ACCOUNT_PREFIX);
    }
}
