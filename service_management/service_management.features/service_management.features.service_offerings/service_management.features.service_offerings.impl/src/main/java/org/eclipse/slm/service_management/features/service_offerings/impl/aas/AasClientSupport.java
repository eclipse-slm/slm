package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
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

/**
 * Helpers around the {@code aas.clients.*} modules of the AAS SDK 1.1.0. Builds all clients for API version
 * V3.0, which is spoken by the BaSyx servers (2.0.0-milestone-17) of the SLM stack.
 */
public final class AasClientSupport {

    /** API version of the AAS servers in the SLM stack (BaSyx 2.0.0-milestone-17). */
    public static final ApiVersion API_VERSION = ApiVersion.V3_0;

    private AasClientSupport() {
    }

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
                                        String idShort, String semanticId) {
        var semanticIdReference = semanticId == null ? null : new DefaultReference.Builder()
                .type(ReferenceTypes.EXTERNAL_REFERENCE)
                // a semantic id is a global reference (an IRI), not a reference to a submodel
                .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(semanticId).build())
                .build();
        var descriptor = new DefaultSubmodelDescriptor.Builder()
                .id(submodelId)
                .idShort(idShort)
                .semanticId(semanticIdReference)
                .endpoints(new DefaultEndpoint.Builder()
                        ._interface("SUBMODEL-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder()
                                .endpointProtocol("http")
                                .href(submodelUrl)
                                .build())
                        .build())
                .build();
        registry.upsertSubmodelDescriptor(descriptor);
    }
}
