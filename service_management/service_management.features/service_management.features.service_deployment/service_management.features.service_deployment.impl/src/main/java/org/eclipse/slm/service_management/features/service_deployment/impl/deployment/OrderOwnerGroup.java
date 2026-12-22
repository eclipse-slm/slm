package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Owner group a caller asks for when ordering a service offering. The group gets the owner access of the new instance,
 * so a user may only choose a shared group (/userGroups/<name>) they are a member of. Admins and the internal backend
 * services (service accounts below /backendServices) may choose any shared group.
 */
final class OrderOwnerGroup {

    static final String SHARED_GROUP_PREFIX = "/userGroups/";

    private static final String BACKEND_SERVICES_GROUP_PREFIX = "/backendServices/";

    private OrderOwnerGroup() {
    }

    /**
     * @return the owners of the new instance: the requested group, or null for the default (the user of the order)
     */
    static List<String> ownersOf(JwtAuthenticationToken jwt, String ownerGroup) {
        if (ownerGroup == null || ownerGroup.isBlank()) {
            return null;
        }
        if (!ownerGroup.startsWith(SHARED_GROUP_PREFIX) || ownerGroup.length() == SHARED_GROUP_PREFIX.length()
                || ownerGroup.indexOf('/', SHARED_GROUP_PREFIX.length()) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "ownerGroup has to be a shared group '" + SHARED_GROUP_PREFIX + "<name>'");
        }
        if (!mayUse(jwt, ownerGroup)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Owner group '" + ownerGroup + "' is not one of the caller's groups");
        }
        return List.of(ownerGroup);
    }

    private static boolean mayUse(JwtAuthenticationToken jwt, String ownerGroup) {
        if (jwt == null) {
            return false;
        }
        if (KeycloakTokenUtil.isAdmin(jwt)) {
            return true;
        }
        var groups = KeycloakTokenUtil.getGroups(jwt);
        if (jwt.getToken().hasClaim("client_id")
                && groups.stream().anyMatch(g -> g.startsWith(BACKEND_SERVICES_GROUP_PREFIX))) {
            return true;
        }
        return groups.contains(ownerGroup);
    }
}
