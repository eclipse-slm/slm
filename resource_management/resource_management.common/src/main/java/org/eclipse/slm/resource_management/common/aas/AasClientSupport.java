package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.*;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.*;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClient;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClientFactory;
import org.eclipse.slm.aas.clients.core.error.ConflictException;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Helpers around the {@code aas.clients.*} modules of the AAS SDK 1.1.0.
 * <p>
 * Replaces the registration helpers that were part of the old {@code aas.clients} module
 * ({@code ShellUtils}, {@code SubmodelUtils}, {@code SubmodelRegistryClient#registerSubmodel},
 * {@code AasRepositoryClient#addSubmodelReferenceToAas}) and builds all clients for API version V3.0,
 * which is spoken by the BaSyx servers (2.0.0-milestone-17) of the SLM stack.
 */
public final class AasClientSupport {

    /** API version of the AAS servers in the SLM stack (BaSyx 2.0.0-milestone-17). */
    public static final ApiVersion API_VERSION = ApiVersion.V3_0;

    private AasClientSupport() {
    }

    // region Clients (API version V3.0)

    public static AasRegistryClient aasRegistryClient(AasRegistryClientFactory factory) {
        return factory.clientBuilder().apiVersion(API_VERSION).build();
    }

    public static AasRepositoryClient aasRepositoryClient(AasRepositoryClientFactory factory) {
        return factory.clientBuilder().apiVersion(API_VERSION).build();
    }

    public static SubmodelRegistryClient submodelRegistryClient(SubmodelRegistryClientFactory factory) {
        return factory.clientBuilder().apiVersion(API_VERSION).build();
    }

    public static SubmodelRepositoryClient submodelRepositoryClient(SubmodelRepositoryClientFactory factory) {
        return factory.clientBuilder().apiVersion(API_VERSION).build();
    }

    public static ConceptDescriptionRepositoryClient conceptDescriptionRepositoryClient(ConceptDescriptionRepositoryClientFactory factory) {
        return factory.clientBuilder().apiVersion(API_VERSION).build();
    }

    // endregion

    // region Registry and repository operations

    /**
     * Adds a model reference to the submodel to the shell. A reference that already exists is ignored
     * (the old client did the same); every other error is thrown.
     */
    public static void addSubmodelReference(AasRepositoryClient aasRepositoryClient, String aasId, String submodelId) {
        var reference = new DefaultReference.Builder()
                .type(ReferenceTypes.MODEL_REFERENCE)
                .keys(new DefaultKey.Builder().type(KeyTypes.SUBMODEL).value(submodelId).build())
                .build();
        try {
            aasRepositoryClient.shell(aasId).postSubmodelReference(reference);
        } catch (ConflictException alreadyThere) {
            // Reference exists already
        }
    }

    public static void registerSubmodel(SubmodelRegistryClient registry, String submodelUrl, String submodelId,
                                        String idShort, Reference semanticId) {
        var descriptor = new DefaultSubmodelDescriptor.Builder()
                .id(submodelId)
                .idShort(idShort)
                .semanticId(semanticId)
                .endpoints(submodelEndpoint("http", submodelUrl))
                .build();
        registry.upsertSubmodelDescriptor(descriptor);
    }

    public static void registerSubmodel(SubmodelRegistryClient registry, String submodelUrl, String submodelId,
                                        String idShort, String semanticId) {
        var semanticIdReference = semanticId == null ? null : new DefaultReference.Builder()
                .type(ReferenceTypes.EXTERNAL_REFERENCE)
                // a semantic id is a global reference (an IRI), not a reference to a submodel
                .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(semanticId).build())
                .build();
        registerSubmodel(registry, submodelUrl, submodelId, idShort, semanticIdReference);
    }

    private static Endpoint submodelEndpoint(String scheme, String href) {
        return new DefaultEndpoint.Builder()
                ._interface("SUBMODEL-3.0")
                .protocolInformation(new DefaultProtocolInformation.Builder()
                        .endpointProtocol(scheme)
                        .href(href)
                        .build())
                .build();
    }

    /**
     * Whether {@code endpoint} (the href of a registry descriptor) points into the repository at
     * {@code repositoryBaseUrl}. The registry holds the external URL of the repository (behind Traefik,
     * which checks tokens), the services reach it internally, so only the paths are compared.
     */
    public static boolean isHostedInRepository(String endpoint, String repositoryBaseUrl) {
        if (endpoint == null || repositoryBaseUrl == null) {
            return false;
        }
        try {
            var repositoryPath = URI.create(repositoryBaseUrl).getPath();
            if (repositoryPath == null || repositoryPath.isBlank() || repositoryPath.equals("/")) {
                // No meaningful repository path configured -> fall back to full-URL comparison
                return endpoint.startsWith(repositoryBaseUrl);
            }
            var endpointPath = URI.create(endpoint).getPath();
            return endpointPath != null && endpointPath.startsWith(repositoryPath);
        } catch (IllegalArgumentException e) {
            // Malformed URL -> fall back to the full-URL comparison
            return endpoint.startsWith(repositoryBaseUrl);
        }
    }

    // endregion

    // region Descriptor builders (replace ShellUtils / SubmodelUtils of the old aas.clients)

    public static AssetAdministrationShellDescriptor shellDescriptor(AssetAdministrationShell aas, String scheme, String href) {
        var builder = new DefaultAssetAdministrationShellDescriptor.Builder()
                .id(aas.getId())
                .idShort(aas.getIdShort())
                .description(aas.getDescription())
                .displayName(aas.getDisplayName())
                .extensions(aas.getExtensions())
                .administration(aas.getAdministration())
                .endpoints(new DefaultEndpoint.Builder()
                        ._interface("AAS-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder()
                                .endpointProtocol(scheme)
                                .href(href)
                                .build())
                        .build());
        var assetInformation = aas.getAssetInformation();
        if (assetInformation != null) {
            builder.globalAssetId(assetInformation.getGlobalAssetId())
                    .assetKind(assetInformation.getAssetKind())
                    .assetType(assetInformation.getAssetType())
                    .specificAssetIds(assetInformation.getSpecificAssetIds());
        }
        return builder.build();
    }

    public static SubmodelDescriptor submodelDescriptor(Submodel submodel, String scheme, String href) {
        return new DefaultSubmodelDescriptor.Builder()
                .id(submodel.getId())
                .idShort(submodel.getIdShort())
                .semanticId(submodel.getSemanticId())
                .supplementalSemanticIds(submodel.getSupplementalSemanticIds())
                .description(submodel.getDescription())
                .displayName(submodel.getDisplayName())
                .extensions(submodel.getExtensions())
                .administration(submodel.getAdministration())
                .endpoints(submodelEndpoint(scheme, href))
                .build();
    }

    // endregion

    /**
     * Looks up an element by an idShort path of collections ({@code Coll.Prop}) in a local list of elements.
     */
    public static Optional<SubmodelElement> findSubmodelElement(List<SubmodelElement> elements, String idShortPath) {
        var segments = idShortPath.split("\\.", 2);
        var element = elements.stream().filter(e -> segments[0].equals(e.getIdShort())).findFirst();
        if (element.isEmpty() || segments.length == 1) {
            return element;
        }
        return element.get() instanceof SubmodelElementCollection collection
                ? findSubmodelElement(collection.getValue(), segments[1])
                : Optional.empty();
    }
}
