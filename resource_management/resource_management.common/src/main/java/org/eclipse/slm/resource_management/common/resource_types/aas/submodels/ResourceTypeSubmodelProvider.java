package org.eclipse.slm.resource_management.common.resource_types.aas.submodels;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.core.paging.Page;
import org.eclipse.slm.aas.core.paging.PageRequest;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.SubmodelFilter;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.resource_management.common.resource_types.ResourceTypesManager;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesAas;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Serves one submodel per resource type (id {@code ResourceType-<manufacturer>-<type name>}); all of them belong to
 * the shell {@value ResourceTypesAas#RESOURCE_TYPE_AAS_ID}.
 */
@Component
public class ResourceTypeSubmodelProvider extends TypedSubmodelProvider<String> {

    private final ResourceTypesManager resourceTypesManager;

    public ResourceTypeSubmodelProvider(ResourceTypesManager resourceTypesManager) {
        super(ResourceTypeSubmodel.SUBMODEL_ID_SHORT + "-");
        this.resourceTypesManager = resourceTypesManager;
    }

    @Override
    protected Optional<String> parseKey(String rest) {
        return rest.isBlank() ? Optional.empty() : Optional.of(rest);
    }

    @Override
    protected String formatKey(String key) {
        return key;
    }

    @Override
    protected Optional<Submodel> generate(String manufacturerAndTypeName, RequestContext ctx) {
        var submodelId = submodelId(manufacturerAndTypeName);
        return resourceTypesManager.getResourceTypes().stream()
                .map(ResourceTypeSubmodel::new)
                .filter(submodel -> submodelId.equals(submodel.getId()))
                .map(Submodel.class::cast)
                .findFirst();
    }

    @Override
    public List<String> submodelIdsOf(String shellId, RequestContext ctx) {
        if (!ResourceTypesAas.RESOURCE_TYPE_AAS_ID.equals(shellId)) {
            return List.of();
        }
        return resourceTypesManager.getResourceTypes().stream()
                .map(resourceType -> new ResourceTypeSubmodel(resourceType).getId())
                .toList();
    }

    @Override
    public Page<Submodel> listSubmodels(SubmodelFilter filter, PageRequest page, RequestContext ctx) {
        var submodels = resourceTypesManager.getResourceTypes().stream()
                .map(resourceType -> (Submodel) new ResourceTypeSubmodel(resourceType))
                .toList();
        return Page.last(submodels);
    }
}
