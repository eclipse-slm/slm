package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.SoftwareNameplateSubmodel;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

/**
 * Software Nameplate of a service instance ({@code SoftwareNameplate-Instance-<instance id>}): the nameplate of the
 * installed service offering version plus a collection that identifies the instance and the device it runs on.
 */
@Component
public class InstanceSoftwareNameplateSubmodelProvider extends TypedSubmodelProvider<UUID> {

    public static final String PREFIX = SoftwareNameplateSubmodel.SUBMODEL_ID_PREFIX + "-Instance-";

    private final InstanceProvenanceService provenance;
    private final ServiceOfferingVersionJpaRepository versions;

    public InstanceSoftwareNameplateSubmodelProvider(InstanceProvenanceService provenance,
                                                     ServiceOfferingVersionJpaRepository versions) {
        super(PREFIX);
        this.provenance = provenance;
        this.versions = versions;
    }

    @Override
    protected Optional<UUID> parseKey(String rest) {
        try { return Optional.of(UUID.fromString(rest)); } catch (IllegalArgumentException e) { return Optional.empty(); }
    }

    @Override
    protected String formatKey(UUID key) { return key.toString(); }

    @Override
    protected Optional<Submodel> generate(UUID instanceId, RequestContext ctx) {
        if (!provenance.canRead(instanceId, ctx.principal().orElse(null))) {
            return Optional.empty();
        }
        return provenance.find(instanceId).filter(i -> i.getServiceOfferingVersionId() != null).flatMap(instance ->
                versions.findById(instance.getServiceOfferingVersionId()).map(version -> {
                    var nameplate = new SoftwareNameplateSubmodel(version, submodelId(instanceId),
                            "SoftwareNameplate_Instance_" + instanceId.toString().substring(0, 8));
                    var elements = new ArrayList<>(nameplate.getSubmodelElements());
                    elements.add(new DefaultSubmodelElementCollection.Builder().idShort("SlmServiceInstance").value(java.util.List.of(
                            ChangeLogSubmodel.prop("ServiceInstanceId", instanceId.toString()),
                            ChangeLogSubmodel.prop("ResourceId", String.valueOf(instance.getResourceId())),
                            ChangeLogSubmodel.prop("State", instance.getState()),
                            ChangeLogSubmodel.prop("ServiceOfferingVersionId", String.valueOf(instance.getServiceOfferingVersionId()))
                    )).build());
                    nameplate.setSubmodelElements(elements);
                    return (Submodel) nameplate;
                }));
    }
}
