package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelDescriptorNotFoundException;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSemantics;
import org.eclipse.slm.aas.server.core.endpoint.AasChangeEvent;
import org.eclipse.slm.aas.server.core.endpoint.AasChangePublisher;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.aas.ResourceShellsCreatedEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Makes the AID submodels of the resources findable: registers a descriptor in the Submodel Registry (endpoint: the
 * Resource Management), adds the reference to the resource shell and publishes the change over MQTT
 * ({@code sm-repository/resource-management/submodels/...}, if {@code aas.server.mqtt.enabled}).
 *
 * <p>All work runs on one thread of its own, in the order of the changes, after the transaction that changed the
 * services committed. Registry errors are retried three times; the reconciliation at the next start heals the rest.
 */
@Component
public class AidPublication {

    private static final Logger LOG = LoggerFactory.getLogger(AidPublication.class);
    private static final int ATTEMPTS = 3;

    public static final Reference SEMANTIC_ID = new DefaultReference.Builder()
            .type(ReferenceTypes.EXTERNAL_REFERENCE)
            .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(AidSemantics.SUBMODEL).build())
            .build();

    private final AidSubmodelProvider provider;
    private final AasEndpoint resourcesEndpoint;
    private final ObjectProvider<AasChangePublisher> changePublisher;
    private final SubmodelRegistryClient submodelRegistry;
    private final AasRepositoryClient shellRepository;
    private final URI externalUrl;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            r -> Thread.ofPlatform().daemon().name("aid-publication").unstarted(r));
    private Duration retryDelay = Duration.ofSeconds(2);

    @Autowired
    public AidPublication(AidSubmodelProvider provider,
                          @Qualifier("resourcesEndpoint") AasEndpoint resourcesEndpoint,
                          ObjectProvider<AasChangePublisher> changePublisher,
                          SubmodelRegistryClientFactory submodelRegistryClientFactory,
                          AasRepositoryClientFactory aasRepositoryClientFactory,
                          @Value("${deployment.url}") String externalUrl) {
        this(provider, resourcesEndpoint, changePublisher,
                AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory),
                AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory), URI.create(externalUrl));
    }

    AidPublication(AidSubmodelProvider provider, AasEndpoint resourcesEndpoint,
                   ObjectProvider<AasChangePublisher> changePublisher, SubmodelRegistryClient submodelRegistry,
                   AasRepositoryClient shellRepository, URI externalUrl) {
        this.provider = provider;
        this.resourcesEndpoint = resourcesEndpoint;
        this.changePublisher = changePublisher;
        this.submodelRegistry = submodelRegistry;
        this.shellRepository = shellRepository;
        this.externalUrl = externalUrl;
    }

    void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** Fills the index of the provider from the database and reconciles the registry in the background. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        var resources = provider.resourcesWithInterfaces();
        resources.forEach(id -> provider.setHasInterfaces(id, true));
        LOG.info("{} resources have service interfaces (AID)", resources.size());
        worker.execute(this::reconcile);
    }

    /** Resources that had no shell at start: the references to their AIDs could not be added then. */
    @EventListener(ResourceShellsCreatedEvent.class)
    public void onShellsCreated() {
        worker.execute(this::reconcile);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onProvidedServicesChanged(ProvidedServicesChangedEvent event) {
        worker.execute(() -> sync(event.resourceId()));
    }

    /** The resource's shell and descriptors are removed by the ResourcesAasHandler; here only the event is sent. */
    @EventListener
    public void onResourceEvent(ResourceEvent event) {
        if (event.getOperation() == ResourceEvent.Operation.DELETE && provider.hasInterfaces(event.getResourceId())) {
            var resourceId = event.getResourceId();
            provider.setHasInterfaces(resourceId, false);
            worker.execute(() -> {
                deregister(resourceId);
                publish(AasChangeEvent.Type.SUBMODEL_DELETED, resourceId, deletedPayload(resourceId));
            });
        }
    }

    /** Brings registry, shell and index in line with the database for one resource and publishes the change. */
    void sync(UUID resourceId) {
        try {
            var submodel = provider.build(resourceId);
            var had = provider.hasInterfaces(resourceId);
            if (submodel.isPresent()) {
                provider.setHasInterfaces(resourceId, true);
                register(resourceId);
                publish(had ? AasChangeEvent.Type.SUBMODEL_UPDATED : AasChangeEvent.Type.SUBMODEL_CREATED,
                        resourceId, submodel.get());
            } else if (had) {
                provider.setHasInterfaces(resourceId, false);
                deregister(resourceId);
                publish(AasChangeEvent.Type.SUBMODEL_DELETED, resourceId, deletedPayload(resourceId));
            }
        } catch (RuntimeException e) {
            LOG.error("Publishing the AID of resource [id='{}'] failed: {}", resourceId, e.toString(), e);
        }
    }

    /**
     * At start: registers the AIDs of all resources with interfaces (descriptor and shell reference, no events) and
     * removes descriptors of AIDs this Resource Management serves that no longer have interfaces.
     */
    void reconcile() {
        var registered = 0;
        var removed = 0;
        try {
            for (var resourceId : provider.resourcesWithInterfaces()) {
                if (register(resourceId)) {
                    registered++;
                }
            }
            var ownPrefix = submodelUrl("");
            List<String> orphans = submodelRegistry.streamAllSubmodelDescriptors(500)
                    .filter(d -> d.getId() != null && d.getId().startsWith(AidSubmodelProvider.ID_PREFIX))
                    .filter(d -> provider.key(d.getId()).map(id -> !provider.hasInterfaces(id)).orElse(false))
                    .filter(d -> d.getEndpoints() != null && d.getEndpoints().stream().anyMatch(e ->
                            e.getProtocolInformation() != null && e.getProtocolInformation().getHref() != null
                                    && e.getProtocolInformation().getHref().startsWith(ownPrefix)))
                    .map(d -> d.getId())
                    .toList();
            for (var submodelId : orphans) {
                provider.key(submodelId).ifPresent(this::deregister);
                removed++;
            }
            LOG.info("Reconciled the AIDs in the registry: {} registered, {} orphans removed", registered, removed);
        } catch (RuntimeException e) {
            LOG.error("Reconciling the AIDs in the registry failed: {}", e.toString(), e);
        }
    }

    private boolean register(UUID resourceId) {
        var submodelId = AidSubmodelProvider.submodelIdOf(resourceId);
        var ok = retry("register AID descriptor of resource " + resourceId, () ->
                AasClientSupport.registerSubmodel(submodelRegistry, submodelUrl(submodelId), submodelId,
                        AidSubmodelProvider.ID_SHORT, SEMANTIC_ID));
        retry("add AID reference to shell of resource " + resourceId, () ->
                AasClientSupport.addSubmodelReference(shellRepository, ResourceAas.createAasIdFromResourceId(resourceId), submodelId));
        return ok;
    }

    private void deregister(UUID resourceId) {
        var submodelId = AidSubmodelProvider.submodelIdOf(resourceId);
        retry("remove AID descriptor of resource " + resourceId, () -> {
            try {
                submodelRegistry.deleteSubmodelDescriptor(submodelId);
            } catch (SubmodelDescriptorNotFoundException alreadyGone) {
                // done
            }
        });
        retry("remove AID reference from shell of resource " + resourceId, () -> {
            try {
                shellRepository.shell(ResourceAas.createAasIdFromResourceId(resourceId)).deleteSubmodelReference(submodelId);
            } catch (RuntimeException e) {
                if (!isNotFound(e)) {
                    throw e;
                }
            }
        });
    }

    private static boolean isNotFound(Throwable e) {
        for (var t = e; t != null; t = t.getCause()) {
            if (t.getClass().getSimpleName().contains("NotFound")) {
                return true;
            }
        }
        return false;
    }

    private void publish(AasChangeEvent.Type type, UUID resourceId, Submodel submodel) {
        var publisher = changePublisher.getIfAvailable();
        if (publisher == null) {
            return;
        }
        publisher.publish(AasChangeEvent.builder(type, resourcesEndpoint, RequestContext.of(resourcesEndpoint.apiVersion()))
                .submodelId(submodel.getId())
                .submodel(submodel)
                .build());
    }

    /** Deleted: id, idShort and semantic id, so that subscribers can filter without reading the submodel. */
    private static Submodel deletedPayload(UUID resourceId) {
        return new DefaultSubmodel.Builder()
                .id(AidSubmodelProvider.submodelIdOf(resourceId))
                .idShort(AidSubmodelProvider.ID_SHORT)
                .semanticId(SEMANTIC_ID)
                .build();
    }

    private String submodelUrl(String submodelId) {
        if (submodelId.isEmpty()) {
            var url = resourcesEndpoint.submodelUrl(externalUrl, Map.of(), "x");
            return url.substring(0, url.lastIndexOf('/') + 1);
        }
        return resourcesEndpoint.submodelUrl(externalUrl, Map.of(), submodelId);
    }

    private boolean retry(String what, Runnable action) {
        for (var attempt = 1; ; attempt++) {
            try {
                action.run();
                return true;
            } catch (RuntimeException e) {
                if (attempt >= ATTEMPTS) {
                    LOG.warn("Could not {} after {} attempts: {}", what, ATTEMPTS, e.toString());
                    return false;
                }
                try {
                    Thread.sleep(retryDelay.multipliedBy(attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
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
