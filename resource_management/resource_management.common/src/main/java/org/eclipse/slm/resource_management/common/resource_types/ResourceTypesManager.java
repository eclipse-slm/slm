package org.eclipse.slm.resource_management.common.resource_types;

import java.util.stream.Collectors;
import java.util.function.Function;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelFilter;
import org.eclipse.digitaltwin.aas4j.v3.model.MultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.auth.AuthRequestInterceptor;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelEndpoints;
import org.eclipse.slm.aas.submodeltemplates.IDTASubmodelTemplates;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.resources.ResourceType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class ResourceTypesManager {

    private final static Logger LOG = LoggerFactory.getLogger(ResourceTypesManager.class);

    /** With more nameplates they are read in lists instead of one by one. */
    static final int MAX_SINGLE_READS = 50;

    private static final int PAGE_SIZE = 1000;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelRepositoryClient submodelRepositoryClient;


    public ResourceTypesManager(AasRepositoryClientFactory aasRepositoryClientFactory,
                                SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                SubmodelRepositoryClientFactory submodelRepositoryClientFactory
    ) {
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
    }

    public Collection<ResourceType> getResourceTypes() {
        var nameplateSemanticIds = List.of(
                IDTASubmodelTemplates.NAMEPLATE_V2_SUBMODEL_SEMANTIC_ID,
                IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID
        );
        // The shells of the resources are created by the resource management in its own repository. They are read
        // from there internally: the registry holds the external URL, where Traefik rejects requests without a token.
        var submodelIdToShellId = new HashMap<String, String>();
        var shellIdToSubmodelIds = new HashMap<String, List<String>>();
        try {
            aasRepositoryClient.streamAllShells()
                    .filter(shell -> shell.getId() != null && shell.getId().startsWith(ResourceAas.AAS_ID_PREFIX))
                    .forEach(shell -> {
                        var submodelIds = shell.getSubmodels() == null ? List.<String>of() : shell.getSubmodels().stream()
                                .map(submodelRef -> submodelRef.getKeys().get(0).getValue())
                                .toList();
                        submodelIds.forEach(submodelId -> submodelIdToShellId.put(submodelId, shell.getId()));
                        shellIdToSubmodelIds.put(shell.getId(), submodelIds);
                    });
        } catch (AasClientException | RetryableException e) {
            LOG.error("Error fetching the shells of the resources: " + e.getMessage());
            LOG.debug("Stacktrace: ", e);
        }

        // One request per device would take minutes with thousands of devices: everything is read in lists
        var descriptors = submodelRegistryClient.streamAllSubmodelDescriptors()
                .filter(descriptor -> descriptor.getId() != null)
                .collect(Collectors.toMap(SubmodelDescriptor::getId, Function.identity(), (first, second) -> first, LinkedHashMap::new));
        var nameplateSubmodelDescriptors = descriptors.values().stream()
                .filter(descriptor -> descriptor.getSemanticId() != null
                        && descriptor.getSemanticId().getKeys().stream().anyMatch(key -> nameplateSemanticIds.contains(key.getValue())))
                .toList();

        var ownNameplates = readOwnNameplates(nameplateSemanticIds, nameplateSubmodelDescriptors.size());
        var nameplateSubmodels = new ArrayList<Submodel>();
        for (var nameplateSubmodelDescriptor : nameplateSubmodelDescriptors) {
            try {
                var nameplateSubmodel = getSubmodel(nameplateSubmodelDescriptor, ownNameplates);
                if (nameplateSubmodel != null) {
                    nameplateSubmodels.add(nameplateSubmodel);
                }
            }
            catch (Exception e) {
                LOG.error("Error fetching nameplate submodel with id '" + nameplateSubmodelDescriptor.getId() + "': " + e.getMessage());
                LOG.debug("Stacktrace: ", e);
            }
        }

        var resourceTypes = new HashMap<String, ResourceType>();
        for (var nameplateSubmodel : nameplateSubmodels) {
            try {
                var elements = nameplateSubmodel.getSubmodelElements();
                var manufacturerNameValue = AasClientSupport.findSubmodelElement(elements, "ManufacturerName")
                        .flatMap(ResourceTypesManager::valueOf);
                // Nameplate V2 uses MultiLanguageProperties, V3 a Property for ManufacturerProductType; both are
                // accepted. Devices created in the UI have no ManufacturerProductType, only the product designation.
                var manufacturerProductTypeValue = AasClientSupport.findSubmodelElement(elements, "ManufacturerProductType")
                        .flatMap(ResourceTypesManager::valueOf)
                        .or(() -> AasClientSupport.findSubmodelElement(elements, "ManufacturerProductDesignation")
                                .flatMap(ResourceTypesManager::valueOf));

                if (manufacturerNameValue.isPresent() && manufacturerProductTypeValue.isPresent()) {
                    ResourceType resourceType;
                    if (resourceTypes.containsKey(manufacturerProductTypeValue.get())) {
                        resourceType = resourceTypes.get(manufacturerProductTypeValue.get());
                    } else {
                        resourceType = new ResourceType(manufacturerProductTypeValue.get(), manufacturerNameValue.get());
                        resourceTypes.put(resourceType.getTypeName(), resourceType);
                    }

                    if (submodelIdToShellId.containsKey(nameplateSubmodel.getId())) {
                        var shellId = submodelIdToShellId.get(nameplateSubmodel.getId());
                        if (shellId.contains(ResourceAas.AAS_ID_PREFIX)) {
                            var resourceId = UUID.fromString(shellId.replace(ResourceAas.AAS_ID_PREFIX, ""));
                            resourceType.addResourceInstanceId(resourceId);

                            var submodelIds = shellIdToSubmodelIds.get(shellId);
                            for (var submodelId : submodelIds) {
                                var optionalSubmodelDescriptor = Optional.ofNullable(descriptors.get(submodelId));
                                if (optionalSubmodelDescriptor.isPresent()) {
                                    var semanticId = optionalSubmodelDescriptor.get().getSemanticId();
                                    if (semanticId != null) {
                                        if (semanticId.getKeys() != null && !semanticId.getKeys().isEmpty()) {
                                            var semanticIdValue = semanticId.getKeys().get(0).getValue();
                                            if (semanticIdValue.equals(IDTASubmodelTemplates.SOFTWARE_NAMEPLATE_SUBMODEL_SEMANTIC_ID)) {
                                                if (!resourceType.getSoftwareNameplateIds().contains(submodelId)) {
                                                    resourceType.getSoftwareNameplateIds().add(submodelId);
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                } else {
                    LOG.debug("Skipping submodel with id '" + nameplateSubmodel.getId() + "', because of missing ManufacturerName or ManufacturerProductType/-Designation");
                }
            } catch (Exception e) {
                LOG.debug("Error processing nameplate submodel: " + e.getMessage(), e);
            }
        }

        return resourceTypes.values();
    }

    /** The nameplates of our own repository by id. What is missing here is read one by one. */
    private Map<String, Submodel> readOwnNameplates(List<String> semanticIds, int expected) {
        var nameplates = new HashMap<String, Submodel>();
        if (expected <= MAX_SINGLE_READS) {
            return nameplates;
        }
        for (var semanticId : semanticIds) {
            try (var submodels = submodelRepositoryClient.streamAllSubmodels(
                    SubmodelFilter.none().withSemanticId(semanticId), PAGE_SIZE)) {
                submodels.forEach(submodel -> nameplates.put(submodel.getId(), submodel));
            } catch (AasClientException | RetryableException e) {
                LOG.warn("The nameplates cannot be read as a list: {}", e.getMessage());
            }
        }
        return nameplates;
    }

    /**
     * Reads a submodel. A submodel of our own repository is read internally, any other one (e.g. served by a device)
     * through the endpoint of its descriptor.
     */
    private Submodel getSubmodel(SubmodelDescriptor descriptor, Map<String, Submodel> ownSubmodels) {
        var endpoint = descriptor.getEndpoints() == null || descriptor.getEndpoints().isEmpty()
                ? null
                : descriptor.getEndpoints().get(0).getProtocolInformation().getHref();
        if (AasClientSupport.isHostedInRepository(endpoint, submodelRepositoryClient.baseUrl())) {
            var submodel = ownSubmodels.get(descriptor.getId());
            return submodel != null ? submodel : submodelRepositoryClient.findSubmodel(descriptor.getId()).orElse(null);
        }
        return SubmodelEndpoints.forDescriptor(descriptor, (AuthRequestInterceptor) null).getSubmodel();
    }

    /**
     * The value of a Property, or of a MultiLanguageProperty (English preferred, otherwise the first language).
     */
    static Optional<String> valueOf(SubmodelElement element) {
        String value = null;
        if (element instanceof Property property) {
            value = property.getValue();
        } else if (element instanceof MultiLanguageProperty mlp && mlp.getValue() != null && !mlp.getValue().isEmpty()) {
            value = mlp.getValue().stream()
                    .filter(langString -> langString.getLanguage() != null && langString.getLanguage().toLowerCase().startsWith("en"))
                    .findFirst()
                    .orElse(mlp.getValue().get(0))
                    .getText();
        }
        return Optional.ofNullable(value).map(String::trim).filter(v -> !v.isEmpty());
    }
}
