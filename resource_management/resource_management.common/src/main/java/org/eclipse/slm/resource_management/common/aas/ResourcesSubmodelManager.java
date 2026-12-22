package org.eclipse.slm.resource_management.common.aas;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.aasx.AASXDeserializer;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.aasx.AASXSerializer;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.SerializationException;
import org.eclipse.digitaltwin.aas4j.v3.model.ConceptDescription;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEnvironment;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.digitaltwin.aas4j.v3.model.Environment;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import feign.RetryableException;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClient;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClientFactory;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.resource_management.common.aas.ShellNotFoundException;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo.DeviceInfoSubmodel;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3Submodel;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.search.ResourceAasChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class ResourcesSubmodelManager {

    private static final Logger LOG = LoggerFactory.getLogger(ResourcesSubmodelManager.class);

    /** IdShorts of the submodels Resource Management maintains itself; they are never replaced from outside. */
    public static final Set<String> PLATFORM_SUBMODEL_ID_SHORTS = Set.of(
            DigitalNameplateV3Submodel.SUBMODEL_IDSHORT,
            ResourcesAasHandler.SUBMODEL_PLATFORM_RESOURCES_ID_SHORT,
            DeviceInfoSubmodel.SUBMODEL_ID_SHORT,
            org.eclipse.slm.resource_management.common.aas.submodels.aid.AidSubmodelProvider.ID_SHORT,
            org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeSubmodel.ID_SHORT,
            org.eclipse.slm.resource_management.common.aas.submodels.location.LocationSubmodel.ID_SHORT);

    private final AasRegistryClient aasRegistryClient;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelRepositoryClient submodelRepositoryClient;

    private final ConceptDescriptionRepositoryClient conceptDescriptionRepositoryClient;

    private final ApplicationEventPublisher events;

    ResourcesSubmodelManager(AasRegistryClientFactory aasRegistryClientFactory,
                             AasRepositoryClientFactory aasRepositoryClientFactory,
                             SubmodelRegistryClientFactory submodelRegistryClientFactory,
                             SubmodelRepositoryClientFactory submodelRepositoryClientFactory,
                             ConceptDescriptionRepositoryClientFactory conceptDescriptionRepositoryClientFactory,
                             ApplicationEventPublisher events) {
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
        this.events = events;
        this.conceptDescriptionRepositoryClient = AasClientSupport.conceptDescriptionRepositoryClient(conceptDescriptionRepositoryClientFactory);
    }

    public List<SubmodelDescriptor> getSubmodels(BasicResource resource) {
        var submodelDescriptors = new ArrayList<SubmodelDescriptor>();

        var aasId = ResourceAas.createAasIdFromResourceId(resource.getId());
        var aasOptional = aasRepositoryClient.findShell(aasId);
        if (aasOptional.isEmpty()) {
            LOG.error("AAS with ID {} not found", aasId);
            throw new ShellNotFoundException(aasId);
        }
        var aas = aasOptional.get();
        for (var submodelRef : nullToEmpty(aas.getSubmodels())) {
            var submodelId = submodelRef.getKeys().get(0).getValue();
            var submodelDescriptorOptional = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);

            if (submodelDescriptorOptional.isPresent()) {
                submodelDescriptors.add(submodelDescriptorOptional.get());
            }
        }

        return submodelDescriptors;
    }

    /**
     * Selects the submodels of a resource for an export. With {@code idShorts} and/or {@code submodelIds} the
     * submodels with one of these idShorts or IDs; without both all submodels except the platform submodels
     * ({@link #PLATFORM_SUBMODEL_ID_SHORTS}), which Resource Management maintains itself.
     */
    static List<SubmodelDescriptor> selectForExport(List<SubmodelDescriptor> descriptors,
                                                    Set<String> idShorts, Set<String> submodelIds) {
        var shorts = idShorts == null ? Set.<String>of() : idShorts;
        var ids = submodelIds == null ? Set.<String>of() : submodelIds;
        if (shorts.isEmpty() && ids.isEmpty()) {
            return descriptors.stream().filter(d -> !PLATFORM_SUBMODEL_ID_SHORTS.contains(d.getIdShort())).toList();
        }
        return descriptors.stream().filter(d -> shorts.contains(d.getIdShort()) || ids.contains(d.getId())).toList();
    }

    /**
     * The submodels of the resource {@code resource} selected by {@link #selectForExport} as AASX, together with the
     * concept descriptions they refer to. The submodel IDs get back the form the import expects: the suffix
     * {@code -<resourceId>} the import appends is removed, so that importing the file into a resource again yields the
     * same IDs. Returns null if no submodel is selected. Submodels that are not in the submodel repository (remote ones) are left out; supplementary files of
     * submodels are not included.
     */
    public byte[] exportSubmodelsAsAasx(BasicResource resource, Set<String> idShorts, Set<String> submodelIds)
            throws SerializationException, IOException {
        var selected = selectForExport(this.getSubmodels(resource), idShorts, submodelIds);
        if (selected.isEmpty()) {
            return null;
        }
        return this.exportAasx(resource.getId(), selected);
    }

    byte[] exportAasx(UUID resourceId, Collection<SubmodelDescriptor> selected)
            throws SerializationException, IOException {
        var suffix = "-" + resourceId;
        var submodels = new ArrayList<Submodel>();
        var conceptDescriptions = new LinkedHashMap<String, ConceptDescription>();
        for (var descriptor : selected) {
            var submodel = this.submodelRepositoryClient.findSubmodel(descriptor.getId());
            if (submodel.isEmpty()) {
                LOG.warn("Submodel '{}' of resource '{}' is not in the submodel repository, not exported",
                        descriptor.getId(), resourceId);
                continue;
            }
            var exported = submodel.get();
            if (exported.getId() != null && exported.getId().endsWith(suffix)) {
                exported.setId(exported.getId().substring(0, exported.getId().length() - suffix.length()));
            }
            submodels.add(exported);
            for (var key : semanticIdKeys(exported)) {
                if (!conceptDescriptions.containsKey(key)) {
                    this.conceptDescriptionRepositoryClient.findConceptDescription(key)
                            .ifPresent(cd -> conceptDescriptions.put(key, cd));
                }
            }
        }
        var environment = new DefaultEnvironment.Builder().submodels(submodels)
                .conceptDescriptions(new ArrayList<>(conceptDescriptions.values())).build();
        var out = new ByteArrayOutputStream();
        new AASXSerializer().write(environment, List.of(), out);
        return out.toByteArray();
    }

    /** IDs of the concept descriptions the submodel and its elements refer to via their semantic ID. */
    private static Set<String> semanticIdKeys(Submodel submodel) {
        var keys = new java.util.LinkedHashSet<String>();
        addSemanticId(keys, submodel.getSemanticId());
        collectSemanticIds(keys, submodel.getSubmodelElements());
        return keys;
    }

    private static void collectSemanticIds(Set<String> keys,
                                           List<? extends org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement> elements) {
        for (var element : nullToEmpty(elements)) {
            addSemanticId(keys, element.getSemanticId());
            if (element instanceof org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection collection) {
                collectSemanticIds(keys, collection.getValue());
            } else if (element instanceof org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementList list) {
                collectSemanticIds(keys, list.getValue());
            }
        }
    }

    private static void addSemanticId(Set<String> keys, org.eclipse.digitaltwin.aas4j.v3.model.Reference reference) {
        if (reference != null) {
            for (var key : nullToEmpty(reference.getKeys())) {
                if (key.getValue() != null) {
                    keys.add(key.getValue());
                }
            }
        }
    }

    public void addSubmodelsFromAASX(String aasId, InputStream aasxFileInputStream)
            throws IOException, InvalidFormatException, DeserializationException {
        var aasxDeserializer = new AASXDeserializer(aasxFileInputStream);
        var environment = aasxDeserializer.read();
        this.addSubmodelsFromEnvironment(aasId, environment);
    }

    /**
     * Adds the submodels and concept descriptions of {@code environment} to the AAS {@code aasId}. Lists the
     * environment does not contain (e.g. an empty {@code <conceptDescriptions />} element, which the XML deserializer
     * turns into {@code null}) are treated as empty.
     */
    void addSubmodelsFromEnvironment(String aasId, Environment environment) {
        for (var submodel : nullToEmpty(environment.getSubmodels())) {
            var resourceId = ResourceAas.getResourceIdFromAasId(aasId);
            var submodelId = submodel.getId() + "-" + resourceId;
            submodel.setId(submodelId);
            try {
                if (this.submodelRepositoryClient.findSubmodel(submodelId).isPresent()) {
                    try {
                        LOG.debug("Submodel with id '" + submodelId + "' already exists, deleting it");
                        this.submodelRepositoryClient.deleteSubmodel(submodelId);
                    } catch (Exception e) {
                        LOG.error("Failed to delete submodel with id '" + submodelId + "': {}", e.getMessage());
                    }
                }
                this.submodelRepositoryClient.upsertSubmodel(submodel);
                AasClientSupport.addSubmodelReference(this.aasRepositoryClient, aasId, submodel.getId());
            } catch (Exception e) {
                LOG.error("Failed to create submodel with id '" + submodelId + "': {}", e.getMessage());
            }
        }

        ResourceAccess.resourceId(aasId).ifPresent(id -> this.events.publishEvent(new ResourceAasChangedEvent(id)));

        for (var conceptDescription : nullToEmpty(environment.getConceptDescriptions())) {
            try {
                this.conceptDescriptionRepositoryClient.upsertConceptDescription(conceptDescription);
            } catch (AasClientException | RetryableException e) {
                LOG.error("Failed to create concept description with id '" + conceptDescription.getId() + "': {}", e.getMessage());
            }
        }
    }

    /**
     * Creates or replaces {@code submodel} in the submodel repository and references it from the AAS of the resource
     * (the registry descriptor is maintained by the repository's registry integration).
     *
     * @throws ShellNotFoundException if the resource has no AAS
     */
    public void createOrReplaceSubmodel(UUID resourceId, Submodel submodel) {
        var aasId = ResourceAas.createAasIdFromResourceId(resourceId);
        if (this.aasRepositoryClient.findShell(aasId).isEmpty()) {
            throw new ShellNotFoundException(aasId);
        }
        this.submodelRepositoryClient.upsertSubmodel(submodel);
        AasClientSupport.addSubmodelReference(this.aasRepositoryClient, aasId, submodel.getId());
        this.events.publishEvent(new ResourceAasChangedEvent(resourceId));
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list != null ? list : List.of();
    }

    public void deleteSubmodel(UUID resourceId, String submodelId) {
        var aasId = ResourceAas.createAasIdFromResourceId(resourceId);

        this.submodelRepositoryClient.deleteSubmodel(submodelId);
        this.aasRepositoryClient.shell(aasId).deleteSubmodelReference(submodelId);
        this.events.publishEvent(new ResourceAasChangedEvent(resourceId));
    }
}
