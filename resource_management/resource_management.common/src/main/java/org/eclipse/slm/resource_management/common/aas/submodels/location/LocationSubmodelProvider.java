package org.eclipse.slm.resource_management.common.aas.submodels.location;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Serves the submodel {@link LocationSubmodel} of every resource with a location (id
 * {@code LocationHierarchy-<resource id>}), generated on each request from the database: a renamed or moved location
 * shows up at all its devices at once. No location: no submodel (404). Readable by whoever may see the resource.
 */
@Component
public class LocationSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ResourceAccess resources;
    private final ResourceJpaRepository resourceRepository;
    private final LocationHandler locations;

    public LocationSubmodelProvider(ResourceAccess resources, ResourceJpaRepository resourceRepository,
                                    LocationHandler locations) {
        super(LocationSubmodel.ID_PREFIX);
        this.resources = resources;
        this.resourceRepository = resourceRepository;
        this.locations = locations;
    }

    @Override
    protected Optional<UUID> parseKey(String rest) {
        try {
            return Optional.of(UUID.fromString(rest));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Override
    protected String formatKey(UUID resourceId) {
        return resourceId.toString();
    }

    @Override
    protected Optional<Submodel> generate(UUID resourceId, RequestContext ctx) {
        return resources.mayReadAas(resourceId) ? build(resourceId) : Optional.empty();
    }

    /** The submodel without access check (for publishing); empty if the resource has no location. */
    Optional<Submodel> build(UUID resourceId) {
        return resourceRepository.findById(resourceId)
                .filter(resource -> resource.getLocationId() != null)
                .flatMap(resource -> {
                    var path = locations.getPath(resource.getLocationId());
                    return path.isEmpty() ? Optional.empty() : Optional.of(LocationSubmodel.build(resource, path));
                });
    }

    @Override
    public List<String> submodelIdsOf(String shellId, RequestContext ctx) {
        return ResourceAccess.resourceId(shellId)
                .filter(resourceId -> build(resourceId).isPresent())
                .map(this::submodelId)
                .stream().toList();
    }
}
