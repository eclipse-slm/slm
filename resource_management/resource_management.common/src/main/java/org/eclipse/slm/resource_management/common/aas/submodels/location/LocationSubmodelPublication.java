package org.eclipse.slm.resource_management.common.aas.submodels.location;

import jakarta.annotation.PreDestroy;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelDescriptorNotFoundException;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.aas.ResourceShellsCreatedEvent;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourceLocationsChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Makes the {@link LocationSubmodel} of the resources findable: a descriptor in the Submodel Registry (endpoint: the
 * Resource Management) and a reference in the shell of the resource, as long as it has a location. The content needs no
 * publishing, the submodel is generated on each request. All work runs on one background thread in the order of the
 * changes; what fails is made up for at the next start.
 */
@Component
public class LocationSubmodelPublication {

    private static final Logger LOG = LoggerFactory.getLogger(LocationSubmodelPublication.class);

    private final ResourceJpaRepository resources;
    private final AasEndpoint resourcesEndpoint;
    private final SubmodelRegistryClient submodelRegistry;
    private final AasRepositoryClient shellRepository;
    private final URI externalUrl;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            r -> Thread.ofPlatform().daemon().name("location-submodels").unstarted(r));

    @Autowired
    public LocationSubmodelPublication(ResourceJpaRepository resources,
                                       @Qualifier("resourcesEndpoint") AasEndpoint resourcesEndpoint,
                                       SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                       AasRepositoryClientFactory aasRepositoryClientFactory,
                                       @Value("${deployment.url}") String externalUrl) {
        this(resources, resourcesEndpoint, AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory),
                AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory), URI.create(externalUrl));
    }

    LocationSubmodelPublication(ResourceJpaRepository resources, AasEndpoint resourcesEndpoint,
                                SubmodelRegistryClient submodelRegistry, AasRepositoryClient shellRepository,
                                URI externalUrl) {
        this.resources = resources;
        this.resourcesEndpoint = resourcesEndpoint;
        this.submodelRegistry = submodelRegistry;
        this.shellRepository = shellRepository;
        this.externalUrl = externalUrl;
    }

    @EventListener({ApplicationReadyEvent.class, ResourceShellsCreatedEvent.class})
    public void onStart() {
        worker.execute(this::reconcile);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onLocationsChanged(ResourceLocationsChangedEvent event) {
        for (var resourceId : event.resourceIds()) {
            worker.execute(() -> sync(resourceId));
        }
    }

    /** Brings registry and shell in line with the database for one resource. */
    void sync(UUID resourceId) {
        try {
            var resource = resources.findById(resourceId);
            if (resource.isEmpty()) {
                return;   // deleted with its shell and descriptors by the ResourcesAasHandler
            }
            if (resource.get().getLocationId() != null) {
                register(resourceId);
            } else {
                deregister(resourceId);
            }
        } catch (RuntimeException e) {
            LOG.warn("Publishing the location submodel of resource [id='{}'] failed: {}", resourceId, e.toString());
        }
    }

    /** Registers what is missing and removes what is left over, e.g. after changes while the AAS servers were down. */
    void reconcile() {
        try {
            var withLocation = new HashSet<UUID>();
            var resourceIds = new HashMap<String, UUID>();
            for (BasicResource resource : resources.findAll()) {
                resourceIds.put(LocationSubmodel.submodelIdOf(resource.getId()), resource.getId());
                if (resource.getLocationId() != null) {
                    withLocation.add(resource.getId());
                }
            }
            var registered = new HashSet<UUID>();
            submodelRegistry.streamAllSubmodelDescriptors()
                    .map(descriptor -> resourceIds.get(descriptor.getId()))
                    .filter(java.util.Objects::nonNull)
                    .forEach(registered::add);
            var referenced = new HashSet<UUID>();
            var shellIds = new HashSet<String>();
            shellRepository.streamAllShells()
                    .peek(shell -> shellIds.add(shell.getId()))
                    .filter(shell -> shell.getSubmodels() != null)
                    .flatMap(shell -> shell.getSubmodels().stream())
                    .map(reference -> resourceIds.get(reference.getKeys().get(0).getValue()))
                    .filter(java.util.Objects::nonNull)
                    .forEach(referenced::add);

            var outdated = new HashSet<UUID>();
            withLocation.stream().filter(id -> !registered.contains(id) || !referenced.contains(id)).forEach(outdated::add);
            registered.stream().filter(id -> !withLocation.contains(id)).forEach(outdated::add);
            referenced.stream().filter(id -> !withLocation.contains(id)).forEach(outdated::add);
            // Resources without a shell follow with the ResourceShellsCreatedEvent
            outdated.removeIf(id -> withLocation.contains(id) && !shellIds.contains(ResourceAas.createAasIdFromResourceId(id)));
            outdated.forEach(this::sync);
            LOG.info("Reconciled the location submodels in the registry: {} resources with location, {} updated",
                    withLocation.size(), outdated.size());
        } catch (RuntimeException e) {
            LOG.warn("Reconciling the location submodels in the registry failed: {}", e.toString());
        }
    }

    private void register(UUID resourceId) {
        var submodelId = LocationSubmodel.submodelIdOf(resourceId);
        AasClientSupport.registerSubmodel(submodelRegistry, resourcesEndpoint.submodelUrl(externalUrl, Map.of(), submodelId),
                submodelId, LocationSubmodel.ID_SHORT, LocationSubmodel.SEMANTIC_ID);
        AasClientSupport.addSubmodelReference(shellRepository, ResourceAas.createAasIdFromResourceId(resourceId), submodelId);
    }

    private void deregister(UUID resourceId) {
        var submodelId = LocationSubmodel.submodelIdOf(resourceId);
        try {
            submodelRegistry.deleteSubmodelDescriptor(submodelId);
        } catch (SubmodelDescriptorNotFoundException alreadyGone) {
            // done
        }
        var shell = shellRepository.findShell(ResourceAas.createAasIdFromResourceId(resourceId));
        if (shell.isPresent() && shell.get().getSubmodels() != null && shell.get().getSubmodels().stream()
                .anyMatch(reference -> submodelId.equals(reference.getKeys().get(0).getValue()))) {
            shellRepository.shell(shell.get().getId()).deleteSubmodelReference(submodelId);
        }
    }

    /** Waits until the queued work is done (tests). */
    void awaitIdle() throws Exception {
        worker.submit(() -> { }).get(30, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }
}
