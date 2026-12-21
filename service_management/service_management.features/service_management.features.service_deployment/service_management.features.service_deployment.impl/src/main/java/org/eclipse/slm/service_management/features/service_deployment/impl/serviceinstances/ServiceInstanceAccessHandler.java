package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrant;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrantRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessLevel;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Who may access a service instance and how ({@link ServiceInstanceAccessLevel}): reading needs read access, changing
 * needs owner access (WRITE; admins bypass, the system role does not). Every change is recorded in the change log of
 * the instance (action {@value #ACCESS_CHANGED}). An instance always keeps at least one owner.
 */
@Component
public class ServiceInstanceAccessHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceInstanceAccessHandler.class);

    public static final String ACCESS_CHANGED = "ACCESS_CHANGED";

    private final ServiceInstancesHandler serviceInstancesHandler;
    private final ServiceInstancePersistence persistence;
    private final AccessSubjectDirectory directory;
    private final ChangeLogServiceImpl changeLog;

    public ServiceInstanceAccessHandler(ServiceInstancesHandler serviceInstancesHandler,
                                        ServiceInstancePersistence persistence,
                                        AccessSubjectDirectory directory,
                                        ChangeLogServiceImpl changeLog) {
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.persistence = persistence;
        this.directory = directory;
        this.changeLog = changeLog;
    }

    public List<ServiceInstanceAccessGrant> getAccess(JwtAuthenticationToken jwt, UUID serviceInstanceId)
            throws ServiceInstanceNotFoundException {
        this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwt, AccessMode.READ);
        return this.persistence.getGrants(serviceInstanceId).stream()
                .map(grant -> {
                    var subject = this.directory.describe(grant.getSubject());
                    return new ServiceInstanceAccessGrant(grant.getSubject(), toApi(grant.getAccessLevel()),
                            subject.type(), subject.displayName());
                })
                .toList();
    }

    @Transactional
    public ServiceInstanceAccessGrant grant(JwtAuthenticationToken jwt, UUID serviceInstanceId,
                                            ServiceInstanceAccessGrantRequest request)
            throws ServiceInstanceNotFoundException {
        this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwt, AccessMode.WRITE);
        if (request == null || request.getAccessLevel() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "accessLevel is required");
        }
        var subject = this.directory.resolve(request.getSubjectType(), request.getSubject());
        var level = AccessLevel.valueOf(request.getAccessLevel().name());
        if (level != AccessLevel.OWNER) {
            this.requireAnotherOwner(serviceInstanceId, subject.subject());
        }
        var before = this.levelOf(serviceInstanceId, subject.subject());
        this.persistence.grant(serviceInstanceId, subject.subject(), level);
        this.record(jwt, serviceInstanceId, subject.subject(), subject.displayName(), before, level.name());
        LOG.info("Service instance [{}]: '{}' has access {} (was {})", serviceInstanceId, subject.subject(), level,
                before);
        return new ServiceInstanceAccessGrant(subject.subject(), request.getAccessLevel(), subject.type(),
                subject.displayName());
    }

    @Transactional
    public void revoke(JwtAuthenticationToken jwt, UUID serviceInstanceId, String subject)
            throws ServiceInstanceNotFoundException {
        this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwt, AccessMode.WRITE);
        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "subject is required");
        }
        this.requireAnotherOwner(serviceInstanceId, subject);
        var before = this.levelOf(serviceInstanceId, subject);
        if (!this.persistence.revoke(serviceInstanceId, subject)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "'" + subject + "' has no own access entry for service instance [" + serviceInstanceId + "]");
        }
        this.record(jwt, serviceInstanceId, subject, this.directory.describe(subject).displayName(), before, "NONE");
        LOG.info("Service instance [{}]: access of '{}' removed (was {})", serviceInstanceId, subject, before);
    }

    /** The instance must keep an owner other than this subject. */
    private void requireAnotherOwner(UUID serviceInstanceId, String subject) {
        var otherOwners = new java.util.HashSet<>(this.persistence.getOwnerGroups(serviceInstanceId));
        otherOwners.remove(subject);
        if (otherOwners.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Service instance [" + serviceInstanceId + "] would have no owner left");
        }
    }

    private String levelOf(UUID serviceInstanceId, String subject) {
        return this.persistence.getGrants(serviceInstanceId).stream()
                .filter(grant -> grant.getSubject().equals(subject))
                .map(grant -> grant.getAccessLevel().name())
                .findFirst().orElse("NONE");
    }

    /** Best effort: the change itself is not undone if the log cannot be written. */
    private void record(JwtAuthenticationToken jwt, UUID serviceInstanceId, String subject, String displayName,
                        String from, String to) {
        try {
            var details = new LinkedHashMap<String, String>();
            details.put("subject", subject);
            if (displayName != null) {
                details.put("subjectName", displayName);
            }
            details.put("from", from);
            details.put("to", to);
            var azp = jwt.getToken().getClaimAsString("azp");
            if (azp != null) {
                details.put("via", azp);
            }
            var userName = jwt.getToken().getClaimAsString("preferred_username");
            var actorType = userName != null && userName.startsWith(AccessSubjectDirectory.SERVICE_ACCOUNT_PREFIX)
                    ? ChangeLogActorType.AGENT : ChangeLogActorType.HUMAN;
            var entry = new ChangeLogEntry(UUID.randomUUID(), Instant.now(), ACCESS_CHANGED,
                    new ChangeLogActor(actorType, KeycloakTokenUtil.getUserUuid(jwt), "slm"),
                    null, null, null, null, List.of(), List.of(), null, null, null, null,
                    "Access of " + (displayName != null ? displayName : subject) + ": " + from + " -> " + to,
                    details, null);
            this.changeLog.appendBySlm(serviceInstanceId, entry);
        } catch (RuntimeException e) {
            LOG.warn("Access change of service instance [{}] could not be written to the change log ({})",
                    serviceInstanceId, e.getClass().getSimpleName());
        }
    }

    static ServiceInstanceAccessLevel toApi(AccessLevel level) {
        return ServiceInstanceAccessLevel.valueOf(level.name());
    }
}
