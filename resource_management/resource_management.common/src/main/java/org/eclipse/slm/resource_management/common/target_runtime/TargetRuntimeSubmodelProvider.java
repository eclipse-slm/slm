package org.eclipse.slm.resource_management.common.target_runtime;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Serves the submodel {@code TargetRuntime} of every probed resource (id {@code TargetRuntime-<resource id>}),
 * generated from the table {@code target_runtimes}. Not probed: no submodel (404). Readable by whoever may see the
 * resource.
 */
@Component
public class TargetRuntimeSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ResourceAccess resources;
    private final TargetRuntimeService service;

    public TargetRuntimeSubmodelProvider(ResourceAccess resources, TargetRuntimeService service) {
        super(TargetRuntimeSubmodel.ID_PREFIX);
        this.resources = resources;
        this.service = service;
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
        if (!resources.mayReadAas(resourceId)) {
            return Optional.empty();
        }
        return service.find(resourceId).map(TargetRuntimeSubmodel::build);
    }

    @Override
    public List<String> submodelIdsOf(String shellId, RequestContext ctx) {
        return ResourceAccess.resourceId(shellId)
                .filter(resourceId -> service.find(resourceId).isPresent())
                .map(this::submodelId)
                .stream().toList();
    }
}
