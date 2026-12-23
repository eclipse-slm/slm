package org.eclipse.slm.resource_management.common.access;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Checks the owner group a caller assigns to a new object (resource, remote access, capability service, import).
 * The owner group gets the access policy of the object and, for resources, the Vault policy of its secrets, so a
 * user may only assign a group they are a member of. Admins and the internal backend services may assign any
 * group. Other service accounts (for example of autonomous agents) are treated like users.
 * <p>
 * An internal backend service is a service account token ({@code client_id} claim) whose {@code groups} claim contains
 * a group below {@value #BACKEND_SERVICES_GROUP_PREFIX}: the installation puts the service accounts of the clients of the
 * SLM services (platform_management, resource_management, service_management, notification_service) into
 * {@code /backendServices/<client id>}.
 */
public final class OwnerGroupCheck {

    /** Claim that Keycloak puts into service account tokens, but not into tokens of users. */
    static final String CLAIM_CLIENT_ID = "client_id";

    /** Parent group of the service accounts of the internal SLM services. */
    static final String BACKEND_SERVICES_GROUP_PREFIX = "/backendServices/";

    private OwnerGroupCheck() {
    }

    public static boolean mayAssignOwnerGroup(JwtAuthenticationToken jwtAuthenticationToken, String fullPathOwnerGroupId) {
        if (jwtAuthenticationToken == null || fullPathOwnerGroupId == null) {
            return false;
        }
        if (KeycloakTokenUtil.isAdmin(jwtAuthenticationToken) || isInternalBackendService(jwtAuthenticationToken)) {
            return true;
        }
        return getGroups(jwtAuthenticationToken).contains(fullPathOwnerGroupId);
    }

    /** Service account of one of the SLM services: {@code client_id} claim and a group below /backendServices. */
    public static boolean isInternalBackendService(JwtAuthenticationToken jwtAuthenticationToken) {
        return jwtAuthenticationToken.getToken().hasClaim(CLAIM_CLIENT_ID)
                && getGroups(jwtAuthenticationToken).stream().anyMatch(g -> g.startsWith(BACKEND_SERVICES_GROUP_PREFIX));
    }

    /** Groups claim as list, also when it was built as an array (e.g. in tests). */
    private static Set<String> getGroups(JwtAuthenticationToken jwtAuthenticationToken) {
        var claim = jwtAuthenticationToken.getToken().getClaims().get("groups");
        if (claim instanceof Object[] array) {
            return Arrays.stream(array).map(Object::toString).collect(Collectors.toSet());
        }
        return KeycloakTokenUtil.getGroups(jwtAuthenticationToken);
    }

    /**
     * Throws 403 if the caller may not assign the owner group. An empty owner group passes: the create
     * operations reject it themselves with 400.
     */
    public static void checkOwnerGroup(JwtAuthenticationToken jwtAuthenticationToken, String fullPathOwnerGroupId) {
        if (fullPathOwnerGroupId == null || fullPathOwnerGroupId.isBlank()) {
            return;
        }
        if (!mayAssignOwnerGroup(jwtAuthenticationToken, fullPathOwnerGroupId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Owner group '" + fullPathOwnerGroupId + "' is not one of the caller's groups");
        }
    }
}
