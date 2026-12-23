package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.common.restserver.access.SlmRoles;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Current rights of a user whose token is not available, read from Keycloak and the access policies: a job that waited
 * starts only if its requester still has the rights that were checked when it was requested.
 */
@Component
public class RequesterRights {

    private final KeycloakAdminClient keycloakAdminClient;
    private final AccessControlService accessControlService;

    public RequesterRights(KeycloakAdminClient keycloakAdminClient, AccessControlService accessControlService) {
        this.keycloakAdminClient = keycloakAdminClient;
        this.accessControlService = accessControlService;
    }

    /**
     * The user as a new token would describe them.
     *
     * @return empty if the user was deleted or disabled
     * @throws RuntimeException if Keycloak cannot be asked (not the same as missing rights)
     */
    public Optional<UserContext> userOf(String userId) {
        return this.keycloakAdminClient.getUserAccess(userId).map(RequesterRights::contextOf);
    }

    private static UserContext contextOf(KeycloakUserAccess access) {
        return new UserContext(access.groupPaths(), access.realmRoles().contains(SlmRoles.ADMIN), "", false,
                access.userId());
    }

    /** Those of the given resources, clusters and capability services that the user may access in the given mode. */
    public List<UUID> accessible(Collection<UUID> objectIds, UserContext user, AccessMode mode) {
        return objectIds.stream().filter(id ->
                this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, id, user, mode)
                || this.accessControlService.hasAccess(AccessControlObjectType.CAPABILITY_SERVICE, id, user, mode))
                .toList();
    }

    /**
     * Checks the rights again that the requester of a job had when they requested it.
     *
     * @param objectIds the objects of the job the requester could change then (see {@link #accessible})
     * @throws RequesterRightsLostException with the reason, if a right is missing now
     * @throws RuntimeException             if Keycloak cannot be asked
     */
    public UserContext check(String userId, Collection<UUID> objectIds) {
        return this.check(userId, objectIds, false);
    }

    /** Like {@link #check} for a job whose change request was approved: its requester may be an agent. */
    public UserContext checkApproved(String userId, Collection<UUID> objectIds) {
        return this.check(userId, objectIds, true);
    }

    private UserContext check(String userId, Collection<UUID> objectIds, boolean approved) {
        var access = this.keycloakAdminClient.getUserAccess(userId)
                .orElseThrow(() -> new RequesterRightsLostException("The requester was deleted or disabled"));
        switch (SlmOperatorAccess.decide(access.realmRoles())) {
            case AGENT_OR_DEVICE -> {
                if (!approved || access.realmRoles().contains(SlmRoles.DEVICE)) {
                    throw new RequesterRightsLostException("The requester is an agent or a device now");
                }
            }
            case NOT_OPERATOR -> throw new RequesterRightsLostException(
                    "The requester no longer has the role " + SlmRoles.OPERATOR);
            case ALLOWED -> {
            }
        }
        var user = contextOf(access);
        if (this.accessible(objectIds, user, AccessMode.WRITE).size() != objectIds.size()) {
            throw new RequesterRightsLostException("The requester no longer has access to a resource of the job");
        }
        return user;
    }

    /** The requester of a waiting job lost a right they had when they requested it. */
    public static class RequesterRightsLostException extends RuntimeException {
        public RequesterRightsLostException(String message) {
            super(message);
        }
    }
}
