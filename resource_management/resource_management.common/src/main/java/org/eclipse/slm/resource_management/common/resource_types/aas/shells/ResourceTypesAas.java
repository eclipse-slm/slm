package org.eclipse.slm.resource_management.common.resource_types.aas.shells;

import org.eclipse.digitaltwin.aas4j.v3.model.*;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.*;

import java.util.List;

public class ResourceTypesAas extends DefaultAssetAdministrationShell {

    public static final String RESOURCE_TYPE_AAS_ID = "ResourceTypes";

    /** The submodel references come from the {@code ResourceTypeSubmodelProvider} (submodelIdsOf). */
    public ResourceTypesAas() {
        this.setId("ResourceTypes");
        this.setIdShort("ResourceTypes");
        this.setDisplayName(
                List.of(
                        new DefaultLangStringNameType.Builder()
                                .language("en")
                                .text("Resource Types")
                                .build()
                ));
        this.setDescription(
                List.of(
                        new DefaultLangStringTextType.Builder()
                                .language("en")
                                .text("AAS that contains alls submodels related to resource types")
                                .build()
                ));
        this.setAssetInformation(generateAssetInformation());
    }

    private AssetInformation generateAssetInformation() {
        var assetInformation = new DefaultAssetInformation.Builder()
                .assetKind(AssetKind.INSTANCE)
                .globalAssetId("ResourceTypes")
                .build();
        return assetInformation;
    }

}
