package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Serves the BillOfMaterials submodel of a service offering version (id {@code BillOfMaterials-<version id>}), only
 * for versions with a bill of materials.
 */
@Component
public class BillOfMaterialsSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private static final Logger LOG = LoggerFactory.getLogger(BillOfMaterialsSubmodelProvider.class);

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final BillOfMaterialsSummaryCache billOfMaterialsSummaryCache;

    private final String externalUrl;

    public BillOfMaterialsSubmodelProvider(ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                                           BillOfMaterialsSummaryCache billOfMaterialsSummaryCache,
                                           @Value("${deployment.url}") String externalUrl) {
        super(BillOfMaterialsSubmodel.SUBMODEL_ID_PREFIX + "-");
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.billOfMaterialsSummaryCache = billOfMaterialsSummaryCache;
        this.externalUrl = externalUrl.endsWith("/") ? externalUrl.substring(0, externalUrl.length() - 1) : externalUrl;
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
        // The version row carries no bill of materials, the parsed one comes from the cache
        return serviceOfferingVersionRepository.findById(serviceOfferingVersionId)
                .flatMap(this::toSubmodel);
    }

    private Optional<Submodel> toSubmodel(ServiceOfferingVersion serviceOfferingVersion) {
        try {
            return this.billOfMaterialsSummaryCache.get(serviceOfferingVersion.getId())
                    .map(summary -> new BillOfMaterialsSubmodel(serviceOfferingVersion.getId(), summary,
                            billOfMaterialsUrl(serviceOfferingVersion)));
        } catch (InvalidBillOfMaterialsException e) {
            // Stored ones are checked, only happens for data written around the API
            LOG.warn("Bill of materials of service offering version {} is invalid: {}", serviceOfferingVersion.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    /** REST endpoint the full bill of materials is downloaded from */
    String billOfMaterialsUrl(ServiceOfferingVersion serviceOfferingVersion) {
        return this.externalUrl + ServiceOfferingVersionsRestApiConfig.BASE_PATH
                + "/" + serviceOfferingVersion.getServiceOffering().getId()
                + "/versions/" + serviceOfferingVersion.getId() + "/bill-of-materials";
    }
}
