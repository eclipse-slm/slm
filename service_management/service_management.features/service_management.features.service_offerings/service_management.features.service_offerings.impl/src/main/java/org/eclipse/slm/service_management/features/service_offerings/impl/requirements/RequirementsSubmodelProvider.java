package org.eclipse.slm.service_management.features.service_offerings.impl.requirements;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** Serves the Requirements submodel of a service offering version (id {@code Requirements-<version id>}). */
@Component
public class RequirementsSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    public RequirementsSubmodelProvider(ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository) {
        super(RequirementsSubmodel.SUBMODEL_ID_PREFIX + "-");
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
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
    protected String formatKey(UUID key) {
        return key.toString();
    }

    @Override
    protected Optional<Submodel> generate(UUID serviceOfferingVersionId, RequestContext ctx) {
        return serviceOfferingVersionRepository.findById(serviceOfferingVersionId).map(RequirementsSubmodel::new);
    }
}
