package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Serves the change log submodel of a service instance, generated from the database. Read only: the SDK offers no
 * write path for a plain {@code SubmodelProvider}, so the log can only be extended through {@link ChangeLogService}.
 */
@Component
public class ChangeLogSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ChangeLogService changeLogService;
    private final InstanceProvenanceService provenance;

    public ChangeLogSubmodelProvider(ChangeLogService changeLogService, InstanceProvenanceService provenance) {
        super(ChangeLogSubmodel.SUBMODEL_ID_PREFIX);
        this.changeLogService = changeLogService;
        this.provenance = provenance;
    }

    @Override
    protected Optional<UUID> parseKey(String rest) {
        try { return Optional.of(UUID.fromString(rest)); } catch (IllegalArgumentException e) { return Optional.empty(); }
    }

    @Override
    protected String formatKey(UUID key) { return key.toString(); }

    @Override
    protected Optional<Submodel> generate(UUID serviceInstanceId, RequestContext ctx) {
        if (!provenance.canRead(serviceInstanceId, ctx.principal().orElse(null))) {
            return Optional.empty();
        }
        var entries = changeLogService.getEntries(serviceInstanceId);
        var undeployed = entries.stream().anyMatch(x -> "UNDEPLOY".equals(x.getEntry().getAction())
                && "SUCCESSFUL".equals(x.getEntry().getDetails().get("result")));
        return Optional.of(new ChangeLogSubmodel(serviceInstanceId, entries, changeLogService.verify(serviceInstanceId), undeployed));
    }
}
