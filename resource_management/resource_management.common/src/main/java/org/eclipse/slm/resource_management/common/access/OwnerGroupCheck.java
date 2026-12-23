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
 * user may only assign a group they are a member of. Admins and backend services (service account tokens) may
 * assign any group.
 */
public final class OwnerGroupCheck {

    /** Claim that Keycloak puts into service account tokens, but not into tokens of users. */
    static final String CLAIM_CLIENT_ID = "client_id";

    private OwnerGroupCheck() {
    }

    public static boolean mayAssignOwnerGroup(JwtAuthenticationToken jwtAuthenticationToken, String fullPathOwnerGroupId) {
        if (jwtAuthenticationToken == null || fullPathOwnerGroupId == null) {
            return false;
        }
        if (KeycloakTokenUtil.isAdmin(jwtAuthenticationToken)
                || isServiceAccount(jwtAuthenticationToken)) {
            return true;
        }
        return getGroups(jwtAuthenticationToken).contains(fullPathOwnerGroupId);
    }

    /** Token of a backend service, not of a user. */
    public static boolean isServiceAccount(JwtAuthenticationToken jwtAuthenticationToken) {
        return jwtAuthenticationToken.getToken().hasClaim(CLAIM_CLIENT_ID);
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
