package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.AssetKind;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSpecificAssetId;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;

import java.util.List;
import java.util.UUID;

/**
 * AAS of a service instance. It points to the AAS of the device the instance runs on via the specific asset ids
 * {@code resourceId} and {@code resourceAasId}, so it can be found from the device (asset discovery).
 */
public class ServiceInstanceAas extends DefaultAssetAdministrationShell {

    public static final String AAS_ID_PREFIX = "ServiceInstance_";

    public ServiceInstanceAas(ServiceInstance instance, String resourceAasId, String offeringName, String versionName) {
        this.id = createAasIdFromServiceInstanceId(instance.getId());
        this.idShort = (AAS_ID_PREFIX + offeringName + "-" + versionName + "-" + instance.getId().toString().substring(0, 8))
                .replace(" ", "_").replace(".", "_").replace("(", "").replace(")", "");
        this.assetInformation = new DefaultAssetInformation.Builder()
                .assetKind(AssetKind.INSTANCE)
                .globalAssetId(this.id)
                .specificAssetIds(List.of(
                        new DefaultSpecificAssetId.Builder().name("resourceId").value(instance.getResourceId().toString()).build(),
                        new DefaultSpecificAssetId.Builder().name("resourceAasId").value(resourceAasId).build(),
                        new DefaultSpecificAssetId.Builder().name("serviceOfferingVersionId")
                                .value(instance.getServiceOfferingVersionId().toString()).build()))
                .build();
    }

    public static String createAasIdFromServiceInstanceId(UUID serviceInstanceId) {
        return AAS_ID_PREFIX + serviceInstanceId;
    }
}
