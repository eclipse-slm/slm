package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import jakarta.ws.rs.NotFoundException;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessSubjectType;
import org.keycloak.admin.client.resource.RealmResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Turns users, clients and groups of Keycloak into access policy subjects and back (for display). Users and the
 * service accounts of clients become their personal subject {@code /users/<id>} (matched against the claim
 * {@code sub}, see {@link UserContext#getSubjects()}), groups their full path (matched against the claim
 * {@code groups}). Uses the Admin API with the service account of Service Management.
 */
@Component
public class AccessSubjectDirectory {

    private static final Logger LOG = LoggerFactory.getLogger(AccessSubjectDirectory.class);

    /** User name prefix Keycloak gives the service account of a client. */
    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";

    /** A subject with its kind and a readable name (null if it could not be resolved). */
    public record Subject(String subject, ServiceInstanceAccessSubjectType type, String displayName) {
    }

    private final Supplier<RealmResource> realmResourceSupplier;

    @Autowired
    public AccessSubjectDirectory(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration) {
        this(() -> multiTenantKeycloakRegistration.getRealmResource(multiTenantKeycloakRegistration.getDefaultRealm()));
    }

    public AccessSubjectDirectory(Supplier<RealmResource> realmResourceSupplier) {
        this.realmResourceSupplier = realmResourceSupplier;
    }

    /** The policy subject for a user, client or group; 400 if it does not exist. */
    public Subject resolve(ServiceInstanceAccessSubjectType type, String subject) {
        if (type == null || subject == null || subject.isBlank()) {
            throw badRequest("subjectType and subject are required");
        }
        var realm = this.realmResourceSupplier.get();
        return switch (type) {
            case USER -> resolveUser(realm, subject.trim());
            case CLIENT -> resolveClient(realm, subject.trim());
            case GROUP -> resolveGroup(realm, subject.trim());
        };
    }

    /** Kind and readable name of a stored subject; best effort, never fails. */
    public Subject describe(String subject) {
        if (subject.startsWith(UserContext.USER_SUBJECT_PREFIX)) {
            var id = subject.substring(UserContext.USER_SUBJECT_PREFIX.length());
            try {
                var user = this.realmResourceSupplier.get().users().get(id).toRepresentation();
                var name = user.getUsername();
                if (name != null && name.startsWith(SERVICE_ACCOUNT_PREFIX)) {
                    // Keycloak names the service account after the client id
                    return new Subject(subject, ServiceInstanceAccessSubjectType.CLIENT,
                            name.substring(SERVICE_ACCOUNT_PREFIX.length()));
                }
                return new Subject(subject, ServiceInstanceAccessSubjectType.USER, name);
            } catch (RuntimeException e) {
                LOG.debug("Subject '{}' could not be resolved ({})", subject, e.getClass().getSimpleName());
                return new Subject(subject, ServiceInstanceAccessSubjectType.USER, null);
            }
        }
        return new Subject(subject, ServiceInstanceAccessSubjectType.GROUP, subject);
    }

    private static Subject resolveUser(RealmResource realm, String idOrName) {
        if (isUuid(idOrName)) {
            try {
                var user = realm.users().get(idOrName).toRepresentation();
                return new Subject(UserContext.USER_SUBJECT_PREFIX + user.getId(), ServiceInstanceAccessSubjectType.USER,
                        user.getUsername());
            } catch (NotFoundException e) {
                // not an id, try as user name
            }
        }
        var users = realm.users().searchByUsername(idOrName, true);
        if (users == null || users.size() != 1) {
            throw badRequest("User '" + idOrName + "' not found");
        }
        var user = users.get(0);
        if (user.getUsername() != null && user.getUsername().startsWith(SERVICE_ACCOUNT_PREFIX)) {
            throw badRequest("'" + idOrName + "' is the service account of a client: use subjectType CLIENT");
        }
        return new Subject(UserContext.USER_SUBJECT_PREFIX + user.getId(), ServiceInstanceAccessSubjectType.USER,
                user.getUsername());
    }

    private static Subject resolveClient(RealmResource realm, String clientId) {
        var clients = realm.clients().findByClientId(clientId);
        if (clients == null || clients.isEmpty()) {
            throw badRequest("Client '" + clientId + "' not found");
        }
        var client = clients.get(0);
        if (!Boolean.TRUE.equals(client.isServiceAccountsEnabled())) {
            throw badRequest("Client '" + clientId + "' has no service account (client credentials)");
        }
        var serviceAccount = realm.clients().get(client.getId()).getServiceAccountUser();
        return new Subject(UserContext.USER_SUBJECT_PREFIX + serviceAccount.getId(),
                ServiceInstanceAccessSubjectType.CLIENT, clientId);
    }

    private static Subject resolveGroup(RealmResource realm, String path) {
        if (!path.startsWith("/")) {
            throw badRequest("Group '" + path + "': give the full path, e.g. /userGroups/team-a");
        }
        if (path.startsWith(UserContext.USER_SUBJECT_PREFIX)) {
            throw badRequest("Personal groups /users/<id>: use subjectType USER");
        }
        try {
            var group = realm.getGroupByPath(path);
            return new Subject(Optional.ofNullable(group.getPath()).orElse(path), ServiceInstanceAccessSubjectType.GROUP,
                    group.getPath());
        } catch (NotFoundException e) {
            throw badRequest("Group '" + path + "' not found");
        }
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
