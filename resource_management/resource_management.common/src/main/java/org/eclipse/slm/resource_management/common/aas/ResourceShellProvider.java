package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedShellProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Serves the shell of every resource (id {@code Resource_<resource id>}) at {@code /resources/shells/{aasId}}. Its
 * submodel references are the DeviceInfo submodel plus the submodels the AAS Registry knows for the shell (see the
 * {@code RemoteSubmodelProvider} of the endpoint).
 */
@Component
public class ResourceShellProvider extends TypedShellProvider<UUID> {

    private final ResourceAccess resources;

    public ResourceShellProvider(ResourceAccess resources) {
        super(ResourceAas.AAS_ID_PREFIX);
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
    protected Optional<AssetAdministrationShell> generate(UUID resourceId, RequestContext ctx) {
        return resources.find(resourceId).map(ResourceAas::new);
    }
}
