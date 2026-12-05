package org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Serves the DeviceInfo submodel of every resource (id {@code DeviceInfo-<resource id>}). */
@Component
public class DeviceInfoSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ResourceAccess resources;

    public DeviceInfoSubmodelProvider(ResourceAccess resources) {
        super(DeviceInfoSubmodel.SUBMODEL_ID_SHORT + "-");
        this.resources = resources;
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
        return resources.find(resourceId).map(DeviceInfoSubmodel::new);
    }

    @Override
    public List<String> submodelIdsOf(String shellId, RequestContext ctx) {
        return ResourceAccess.resourceId(shellId).map(this::submodelId).stream().toList();
    }
}
