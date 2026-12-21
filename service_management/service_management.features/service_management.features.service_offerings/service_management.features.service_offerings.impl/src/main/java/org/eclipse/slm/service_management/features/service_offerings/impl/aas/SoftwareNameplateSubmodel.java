package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.*;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.*;
import org.eclipse.slm.aas.model.SubmodelUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SoftwareNameplateSubmodel extends DefaultSubmodel {
    public static final String SUBMODEL_ID_PREFIX = "SoftwareNameplate";

    public static final String SEMANTIC_ID_VALUE = "https://admin-shell.io/idta/SoftwareNameplate/1/0";

    public static final Reference SEMANTIC_ID = new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE).keys(
            new DefaultKey.Builder()
                    .type(KeyTypes.CONCEPT_DESCRIPTION)
                    .value(SEMANTIC_ID_VALUE).build()).build();

    public SoftwareNameplateSubmodel(ServiceOfferingVersion serviceOfferingVersion)  {
        this(serviceOfferingVersion,
                SoftwareNameplateSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId()),
                SoftwareNameplateSubmodel.getSubmodelIdShortForServiceOfferingVersion(serviceOfferingVersion)
                        .replace(" ", "_")
                        .replace(".", "_")
                        .replace("(", "")
                        .replace(")", ""));
    }

    /** Software nameplate of a service offering version under a different submodel id (e.g. of a service instance). */
    public SoftwareNameplateSubmodel(ServiceOfferingVersion serviceOfferingVersion, String submodelId, String submodelIdShort)  {
        super();
        this.id = submodelId;
        this.idShort = submodelIdShort;
        this.setSemanticId(SoftwareNameplateSubmodel.SEMANTIC_ID);

        var smesSoftwareNameplateType = new ArrayList<SubmodelElement>();
        // Property | URIOfTheProduct
        var propURIOfTheProduct = new DefaultProperty.Builder()
                .idShort("URIOfTheProduct")
                .category(SubmodelUtils.CATEGORY_CONSTANT)
                .valueType(DataTypeDefXsd.STRING)
                // no web address of a product exists in the catalog: the URN identifies the product (the offering version)
                .value(serviceOfferingVersion.getId() == null ? null : "urn:slm:service-offering-version:" + serviceOfferingVersion.getId())
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("0173-1#02-AAY811#001"))
                .build();
        smesSoftwareNameplateType.add(propURIOfTheProduct);
        // MLP | ManufacturerName
        var mlpManufacturerName = new DefaultMultiLanguageProperty.Builder()
                .idShort("ManufacturerName")
                .category(SubmodelUtils.CATEGORY_PARAMETER)
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("0173-1#02-AAO677#002"))
                .value(new DefaultLangStringTextType.Builder()
                            .language("en")
                            .text(serviceOfferingVersion.getServiceOffering().getServiceVendor().getName())
                            .build())
                .build();
        smesSoftwareNameplateType.add(mlpManufacturerName);
        // MLP | ManufacturerProductDesignation
        var mlpManufacturerProductDesignation = new DefaultMultiLanguageProperty.Builder()
                .idShort("ManufacturerProductDesignation")
                .category(SubmodelUtils.CATEGORY_PARAMETER)
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("0173-1#02-AAW338#001"))
                .build();
        smesSoftwareNameplateType.add(mlpManufacturerProductDesignation);
        // Property | Version
        var propVersion = new DefaultProperty.Builder()
                .idShort("Version")
                .category(SubmodelUtils.CATEGORY_PARAMETER)
                .valueType(DataTypeDefXsd.STRING)
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("https://admin-shell.io/idta/SoftwareNameplate/1/0/SoftwareNameplate/SoftwareNameplateType/Version"))
                .value(serviceOfferingVersion.getVersion())
                .build();
        smesSoftwareNameplateType.add(propVersion);
        // Property | BuildDate
        var propBuildDate = new DefaultProperty.Builder()
                .idShort("BuildDate")
                .category(SubmodelUtils.CATEGORY_PARAMETER)
                .valueType(DataTypeDefXsd.STRING)
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("https://admin-shell.io/idta/SoftwareNameplate/1/0/SoftwareNameplate/SoftwareNameplateType/BuildDate"))
                .value(isoDate(serviceOfferingVersion))
                .build();
        smesSoftwareNameplateType.add(propBuildDate);
        // Property | ReleaseDate
        var propReleaseDate = new DefaultProperty.Builder()
                .idShort("ReleaseDate")
                .category(SubmodelUtils.CATEGORY_PARAMETER)
                .valueType(DataTypeDefXsd.STRING)
                .qualifiers(SubmodelUtils.QUALIFIER_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("https://admin-shell.io/idta/SoftwareNameplate/1/0/SoftwareNameplate/SoftwareNameplateType/ReleaseDate"))
                .value(isoDate(serviceOfferingVersion))
                .build();
        smesSoftwareNameplateType.add(propReleaseDate);

        ////// Optional
        // MLP ManufacturerProductDescription

        // MLP ManufacturerProductFamily

        // ManufacturerProductType

        // Property SoftwareType

        // MLP VersionName

        // MLP VersionInfo

        // MLP ReleaseNotes

        // Property InstallationURI

        // Property InstallationFile

        // Property InstallerType

        // Property InstallationChecksum: SHA-256 over the deployment definition of this version
        var checksum = deploymentDefinitionChecksum(serviceOfferingVersion);
        if (checksum != null) {
            smesSoftwareNameplateType.add(new DefaultProperty.Builder()
                    .idShort("InstallationChecksum")
                    .category(SubmodelUtils.CATEGORY_PARAMETER)
                    .valueType(DataTypeDefXsd.STRING)
                    .qualifiers(SubmodelUtils.QUALIFIER_ZERO_TO_ONE)
                    .semanticId(SubmodelUtils.generateSemanticId("https://admin-shell.io/idta/SoftwareNameplate/1/0/SoftwareNameplate/SoftwareNameplateType/InstallationChecksum"))
                    .value("sha256:" + checksum)
                    .build());
        }


        var smcSoftwareNameplateType = new DefaultSubmodelElementCollection.Builder()
                .idShort("SoftwareNameplateType")
                .qualifiers(SubmodelUtils.QUALIFIER_ZERO_TO_ONE)
                .semanticId(SubmodelUtils.generateSemanticId("https://admin-shell.io/idta/SoftwareNameplate/1/0/SoftwareNameplate/SoftwareNameplateType"))
                .value(smesSoftwareNameplateType)
                .build();

        this.setSubmodelElements(List.of(smcSoftwareNameplateType));


    }

    /** Creation time of the version in the SLM, used as build and release date (ISO-8601 date). */
    private static String isoDate(ServiceOfferingVersion v) {
        return v.getCreated() == null ? null : v.getCreated().toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate().toString();
    }

    private static String deploymentDefinitionChecksum(ServiceOfferingVersion v) {
        if (v.getDeploymentDefinition() == null) {
            return null;
        }
        try {
            var json = tools.jackson.databind.json.JsonMapper.builder()
                    .enable(tools.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .enable(tools.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                    .build().writeValueAsString(v.getDeploymentDefinition());
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }

    public static String getSubmodelIdForServiceOfferingVersionId(UUID serviceOfferingVersionId) {
        return SoftwareNameplateSubmodel.SUBMODEL_ID_PREFIX + "-" + serviceOfferingVersionId;
    }

    public static String getSubmodelIdShortForServiceOfferingVersion(ServiceOfferingVersion serviceOfferingVersion) {
        return SoftwareNameplateSubmodel.SUBMODEL_ID_PREFIX
                + "-" + serviceOfferingVersion.getServiceOffering().getName()
                + "-" + serviceOfferingVersion.getVersion();
    }
}

