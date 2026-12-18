package org.eclipse.slm.service_management.features.change_requests.api;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.UUID;

/**
 * Identity of a device bound to a service instance. A device (e.g. a local guard on an edge device) authenticates with
 * the instance's own Keycloak client {@code slm-service-<serviceInstanceId>} (client credentials). Its token carries
 * the realm role {@value ChangeManagementRoles#DEVICE} and the claim {@code azp} = {@code slm-service-<serviceInstanceId>}.
 * Only such a token is bound to an instance; a token with the role but another {@code azp} is a device bound to no
 * instance.
 */
public final class DeviceIdentity {

    /** Prefix of the client id of a service instance's own Keycloak client. */
    public static final String CLIENT_ID_PREFIX = "slm-service-";

    /** Claim with the client the token was issued to. */
    public static final String AUTHORIZED_PARTY_CLAIM = "azp";

    private static final String DEVICE_AUTHORITY = "ROLE_" + ChangeManagementRoles.DEVICE;

    private DeviceIdentity() {
    }

    /** Client id of the service instance's own Keycloak client. */
    public static String clientId(UUID serviceInstanceId) {
        return CLIENT_ID_PREFIX + serviceInstanceId;
    }

    /** The caller has the realm role {@value ChangeManagementRoles#DEVICE}, whether bound to an instance or not. */
    public static boolean isDevice(Authentication authentication) {
        if (authentication == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(DEVICE_AUTHORITY::equals);
    }

    /**
     * The service instance a device token is bound to: the token has the role {@value ChangeManagementRoles#DEVICE}
     * and was issued to the client {@code slm-service-<serviceInstanceId>} (claim {@code azp}). Empty for every other
     * caller (persons, API keys, devices of another client).
     */
    public static Optional<UUID> boundServiceInstanceId(Authentication authentication) {
        if (!isDevice(authentication) || !(authentication instanceof JwtAuthenticationToken jwt)) {
            return Optional.empty();
        }
        var authorizedParty = jwt.getToken().getClaimAsString(AUTHORIZED_PARTY_CLAIM);
        if (authorizedParty == null || !authorizedParty.startsWith(CLIENT_ID_PREFIX)) {
            return Optional.empty();
        }
        try {
            var serviceInstanceId = UUID.fromString(authorizedParty.substring(CLIENT_ID_PREFIX.length()));
            // Only the canonical form, so that the client id is exactly the one issued for the instance
            return clientId(serviceInstanceId).equals(authorizedParty) ? Optional.of(serviceInstanceId) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** The token was issued to the instance's own client (claim {@code azp}), regardless of its roles. */
    public static boolean isIssuedToInstanceClient(Authentication authentication, UUID serviceInstanceId) {
        return serviceInstanceId != null && authentication instanceof JwtAuthenticationToken jwt
                && clientId(serviceInstanceId).equals(jwt.getToken().getClaimAsString(AUTHORIZED_PARTY_CLAIM));
    }

    /** A device token bound to exactly this service instance (role and claim {@code azp}). */
    public static boolean isBoundTo(Authentication authentication, UUID serviceInstanceId) {
        return serviceInstanceId != null
                && boundServiceInstanceId(authentication).map(serviceInstanceId::equals).orElse(false);
    }
}
