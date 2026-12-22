package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceObjectTypes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import java.security.Principal;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** State and read access of the provenance of an instance; independent of the live instance. */
@Service
public class InstanceProvenanceService implements org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess {

    public static final String DEPLOYED = "DEPLOYED";
    public static final String UNDEPLOYED = "UNDEPLOYED";
    public static final String FAILED = "FAILED";

    private final InstanceProvenanceRepository repository;

    /** Live access to the instance; null in tests that check only the owner snapshot. */
    private final AccessControlService accessControlService;

    public InstanceProvenanceService(InstanceProvenanceRepository repository) {
        this(repository, (AccessControlService) null);
    }

    public InstanceProvenanceService(InstanceProvenanceRepository repository,
                                     AccessControlService accessControlService) {
        this.repository = repository;
        this.accessControlService = accessControlService;
    }

    @Autowired
    public InstanceProvenanceService(InstanceProvenanceRepository repository,
                                     org.springframework.beans.factory.ObjectProvider<AccessControlService> accessControlService) {
        this(repository, accessControlService.getIfAvailable());
    }

    public Optional<InstanceProvenanceEntity> find(UUID instanceId) {
        return repository.findById(instanceId);
    }

    /** Creates or updates the row; null arguments leave the stored value unchanged. */
    public InstanceProvenanceEntity record(UUID instanceId, UUID resourceId, UUID versionId, String state,
                                           Collection<String> ownerGroups) {
        var e = repository.findById(instanceId).orElseGet(() -> {
            var n = new InstanceProvenanceEntity();
            n.setServiceInstanceId(instanceId);
            return n;
        });
        if (resourceId != null) e.setResourceId(resourceId);
        if (versionId != null) e.setServiceOfferingVersionId(versionId);
        if (ownerGroups != null && !ownerGroups.isEmpty()) e.setOwnerGroups(new java.util.ArrayList<>(ownerGroups));
        if (state != null && !state.equals(e.getState())) {
            e.setState(state);
            e.setStateChangedAt(Instant.now());
        }
        return repository.save(e);
    }

    @Override
    public boolean exists(UUID serviceInstanceId) {
        return repository.existsById(serviceInstanceId);
    }

    @Override
    public boolean canAccess(UUID serviceInstanceId, Principal principal) {
        return canRead(serviceInstanceId, principal);
    }

    public void delete(UUID instanceId) {
        repository.deleteById(instanceId);
    }

    /**
     * Admins, the owners in the snapshot (groups or personal subjects, so it stays readable after undeployment) and
     * whoever may read the live instance (also subjects given read or operate access) may read; without an
     * authenticated user nobody may.
     */
    public boolean canRead(UUID instanceId, Principal principal) {
        if (!(principal instanceof JwtAuthenticationToken jwt) || !((Authentication) jwt).isAuthenticated()) {
            return false;
        }
        var user = UserContext.fromJwt(jwt);
        if (user.isAdmin()) return true;
        var subjects = user.getSubjects();
        if (find(instanceId).map(p -> p.getOwnerGroups().stream().anyMatch(subjects::contains)).orElse(false)) {
            return true;
        }
        return accessControlService != null && !user.isSystem() && accessControlService.hasAccess(
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, instanceId, user, AccessMode.READ);
    }
}
