package org.eclipse.slm.resource_management.common.resource_types.aas.shells;

import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.ShellProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Serves the single shell {@value ResourceTypesAas#RESOURCE_TYPE_AAS_ID} that groups the resource type submodels. */
@Component
public class ResourceTypesShellProvider implements ShellProvider {

    @Override
    public boolean handles(String shellId) {
        return ResourceTypesAas.RESOURCE_TYPE_AAS_ID.equals(shellId);
    }

    @Override
    public Optional<AssetAdministrationShell> getShell(String shellId, RequestContext ctx) {
        return handles(shellId) ? Optional.of(new ResourceTypesAas()) : Optional.empty();
    }
}
