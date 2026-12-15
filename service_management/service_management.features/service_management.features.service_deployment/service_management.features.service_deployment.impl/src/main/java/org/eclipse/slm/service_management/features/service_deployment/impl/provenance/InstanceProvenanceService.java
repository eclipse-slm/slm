package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.common.access.UserContext;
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

    public InstanceProvenanceService(InstanceProvenanceRepository repository) {
        this.repository = repository;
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

    /** Admins and members of an owner group snapshot may read; without an authenticated user nobody may. */
    public boolean canRead(UUID instanceId, Principal principal) {
        if (!(principal instanceof JwtAuthenticationToken jwt) || !((Authentication) jwt).isAuthenticated()) {
            return false;
        }
        var user = UserContext.fromJwt(jwt);
        if (user.isAdmin()) return true;
        return find(instanceId).map(p -> p.getOwnerGroups().stream().anyMatch(g ->
                user.getGroups().contains(g))).orElse(false);
    }
}
