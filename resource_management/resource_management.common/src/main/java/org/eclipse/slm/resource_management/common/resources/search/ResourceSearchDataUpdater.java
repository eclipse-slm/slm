package org.eclipse.slm.resource_management.common.resources.search;

import jakarta.annotation.PreDestroy;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.core.auth.AuthRequestInterceptor;
import org.eclipse.slm.aas.clients.core.auth.JwtAuthenticationTokenAuthRequestInterceptor;
import org.eclipse.slm.aas.clients.core.http.AasClientConfig;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelEndpoints;
import org.eclipse.slm.aas.submodeltemplates.IDTASubmodelTemplates;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.eclipse.slm.resource_management.common.aas.ResourceShellsCreatedEvent;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Keeps {@link ResourceSearchData} current. The values of one resource are read again when we change its submodels or
 * its firmware ({@link ResourceAasChangedEvent}). Submodels that others add (the information service, after a device
 * was created) come without a notice: after a creation the resource is read again some time later, and all resources
 * are read every {@code resource-management.search-data.refresh-interval} (default 6h, 0: never). At start only the
 * resources that have no data yet are read. All work runs on one background thread.
 *
 * <p>Values that cannot be read right now (server down) keep their last known state.
 */
@Component
public class ResourceSearchDataUpdater {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceSearchDataUpdater.class);

    private static final Set<String> NAMEPLATES = Set.of(IDTASubmodelTemplates.NAMEPLATE_V2_SUBMODEL_SEMANTIC_ID,
            IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID);

    /** Collects the changes of one operation (a PATCH writes several properties) into one read. */
    private static final Duration DELAY = Duration.ofSeconds(1);

    /** When the submodels others add to a new resource are expected to be there. */
    private static final List<Duration> DELAYS_AFTER_CREATION = List.of(Duration.ofSeconds(30), Duration.ofMinutes(5));

    /** Stands for the descriptors of all other submodels, which are not worth keeping in memory. */
    private static final SubmodelDescriptor OTHER = new DefaultSubmodelDescriptor();

    private final ResourceSearchDataRepository searchDataRepository;
    private final ResourceJpaRepository resourceRepository;
    private final AasRepositoryClient shellRepository;
    private final SubmodelRegistryClient submodelRegistry;
    private final SubmodelRepositoryClient submodelRepository;
    private final ObjectProvider<KeycloakServiceClient> keycloakServiceClient;
    private final Set<String> trustedHosts = new HashSet<>();
    private final Duration refreshInterval;

    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            r -> Thread.ofPlatform().daemon().name("resource-search-data").unstarted(r));

    @Autowired
    public ResourceSearchDataUpdater(ResourceSearchDataRepository searchDataRepository,
                                     ResourceJpaRepository resourceRepository,
                                     AasRepositoryClientFactory shellRepositoryFactory,
                                     SubmodelRegistryClientFactory submodelRegistryFactory,
                                     SubmodelRepositoryClientFactory submodelRepositoryFactory,
                                     ObjectProvider<KeycloakServiceClient> keycloakServiceClient,
                                     @Value("${deployment.url}") String deploymentUrl,
                                     @Value("${slm.aas.remote.trusted-hosts:aas-environment,resource-self-description-service}")
                                     String[] trustedHosts,
                                     @Value("${resource-management.search-data.refresh-interval:6h}") String refreshInterval) {
        this(searchDataRepository, resourceRepository, AasClientSupport.aasRepositoryClient(shellRepositoryFactory),
                AasClientSupport.submodelRegistryClient(submodelRegistryFactory),
                AasClientSupport.submodelRepositoryClient(submodelRepositoryFactory), keycloakServiceClient,
                deploymentUrl, trustedHosts, DurationStyle.detectAndParse(refreshInterval));
    }

    ResourceSearchDataUpdater(ResourceSearchDataRepository searchDataRepository, ResourceJpaRepository resourceRepository,
                              AasRepositoryClient shellRepository, SubmodelRegistryClient submodelRegistry,
                              SubmodelRepositoryClient submodelRepository,
                              ObjectProvider<KeycloakServiceClient> keycloakServiceClient, String deploymentUrl,
                              String[] trustedHosts, Duration refreshInterval) {
        this.searchDataRepository = searchDataRepository;
        this.resourceRepository = resourceRepository;
        this.shellRepository = shellRepository;
        this.submodelRegistry = submodelRegistry;
        this.submodelRepository = submodelRepository;
        this.keycloakServiceClient = keycloakServiceClient;
        Optional.ofNullable(URI.create(deploymentUrl).getHost()).ifPresent(this.trustedHosts::add);
        Arrays.stream(trustedHosts).map(String::strip).map(host -> host.replaceFirst(":\\d+$", ""))
                .filter(host -> !host.isEmpty()).forEach(this.trustedHosts::add);
        this.refreshInterval = refreshInterval;
    }

    /** The values of a new resource, until its AAS is read. */
    public static ResourceSearchData initial(UUID resourceId, DigitalNameplateV3 nameplate) {
        var values = NameplateValues.of(nameplate);
        var data = new ResourceSearchData(resourceId);
        data.setProduct(values.product());
        data.setManufacturer(values.manufacturer());
        data.setUpdatedAt(Instant.now());
        return data;
    }

    // region Triggers

    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        this.run("Reading the search data of new resources", this::readMissing, Duration.ZERO);
        if (this.refreshInterval.isPositive()) {
            this.worker.scheduleWithFixedDelay(() -> this.logFailure("Refreshing the search data", this::refreshAll),
                    this.refreshInterval.toMillis(), this.refreshInterval.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Resources without shell at start were skipped by {@link #onStart()}. */
    @EventListener(ResourceShellsCreatedEvent.class)
    public void onShellsCreated() {
        this.run("Reading the search data of new resources", this::readMissing, Duration.ZERO);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onAasChanged(ResourceAasChangedEvent event) {
        this.refreshLater(event.resourceId(), DELAY);
        if (event.created()) {
            DELAYS_AFTER_CREATION.forEach(delay -> this.run("Reading the search data of resource " + event.resourceId(),
                    () -> this.refresh(event.resourceId()), delay));
        }
    }

    // First: the listener that deletes the AAS throws if there is none, which ends the event
    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void onResourceEvent(ResourceEvent event) {
        if (event.isDelete()) {
            this.searchDataRepository.findById(event.getResourceId()).ifPresent(this.searchDataRepository::delete);
        }
    }

    private void refreshLater(UUID resourceId, Duration delay) {
        if (this.pending.add(resourceId)) {
            this.run("Reading the search data of resource " + resourceId, () -> {
                this.pending.remove(resourceId);
                this.refresh(resourceId);
            }, delay);
        }
    }

    private void run(String what, Runnable action, Duration delay) {
        this.worker.schedule(() -> this.logFailure(what, action), delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void logFailure(String what, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            LOG.warn("{} failed: {}", what, e.toString());
            LOG.debug("Stacktrace: ", e);
        }
    }

    @PreDestroy
    public void stop() {
        this.worker.shutdownNow();
    }

    // endregion

    // region Reading

    /** Reads the values of one resource from its AAS. A resource without shell keeps its values. */
    void refresh(UUID resourceId) {
        var resource = this.resourceRepository.findById(resourceId);
        if (resource.isEmpty()) {
            return;
        }
        this.shellRepository.findShell(ResourceAas.createAasIdFromResourceId(resourceId))
                .ifPresent(shell -> this.refresh(resource.get(), shell, new Source(this::findDescriptor)));
    }

    void readMissing() {
        var missing = this.searchDataRepository.findResourceIdsWithoutData();
        if (!missing.isEmpty()) {
            this.refreshAll(missing);
        }
    }

    void refreshAll() {
        this.refreshAll(null);
        this.searchDataRepository.deleteAllById(this.searchDataRepository.findOrphans());
    }

    /**
     * Reads the shells and descriptors of all resources in lists instead of one by one, and every software nameplate
     * (shared by the devices of a type) only once.
     *
     * @param only the resources to read; null: all
     */
    private void refreshAll(Set<UUID> only) {
        var start = Instant.now();
        var resources = new HashMap<UUID, BasicResource>();
        this.resourceRepository.findAll().stream().filter(r -> only == null || only.contains(r.getId()))
                .forEach(r -> resources.put(r.getId(), r));
        var descriptors = new HashMap<String, SubmodelDescriptor>();
        this.submodelRegistry.streamAllSubmodelDescriptors()
                .forEach(d -> descriptors.put(d.getId(), isNameplate(d) || isSoftwareNameplate(d) ? d : OTHER));
        var shells = new ArrayList<AssetAdministrationShell>();
        this.shellRepository.streamAllShells()
                .filter(shell -> ResourceAccess.resourceId(shell.getId()).filter(resources::containsKey).isPresent())
                .forEach(shells::add);
        var source = new Source(id -> Optional.ofNullable(descriptors.get(id)));
        var changed = 0;
        for (var shell : shells) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            var resource = resources.get(ResourceAccess.resourceId(shell.getId()).orElseThrow());
            try {
                changed += this.refresh(resource, shell, source) ? 1 : 0;
            } catch (RuntimeException e) {
                LOG.warn("Reading the search data of resource {} failed: {}", resource.getId(), e.toString());
            }
        }
        LOG.info("Read the search data of {} of {} resources in {} s, {} changed", shells.size(), resources.size(),
                Duration.between(start, Instant.now()).toSeconds(), changed);
    }

    private boolean refresh(BasicResource resource, AssetAdministrationShell shell, Source source) {
        var data = this.searchDataRepository.findById(resource.getId())
                .orElseGet(() -> new ResourceSearchData(resource.getId()));
        var before = List.of(Optional.ofNullable(data.getProduct()), Optional.ofNullable(data.getManufacturer()),
                Optional.ofNullable(data.getAvailableFirmwareVersion()));

        var nameplate = new NameplateValues(null, null);
        var softwareNameplates = new ArrayList<Submodel>();
        var nameplateComplete = true;
        var softwareNameplatesComplete = true;
        for (var reference : shell.getSubmodels() == null
                ? List.<org.eclipse.digitaltwin.aas4j.v3.model.Reference>of() : shell.getSubmodels()) {
            var descriptor = source.descriptors.apply(reference.getKeys().get(0).getValue()).orElse(null);
            if (descriptor == null) {
                // Not registered (yet): could be either of them
                nameplateComplete = false;
                softwareNameplatesComplete = false;
                continue;
            }
            if (isNameplate(descriptor)) {
                var submodel = this.read(descriptor);
                nameplateComplete &= submodel.isPresent();
                if (submodel.isPresent()) {
                    nameplate = nameplate.or(NameplateValues.of(submodel.get()));
                }
            } else if (isSoftwareNameplate(descriptor)) {
                var submodel = source.softwareNameplates.computeIfAbsent(descriptor.getId(), id -> this.read(descriptor));
                softwareNameplatesComplete &= submodel.isPresent();
                submodel.ifPresent(softwareNameplates::add);
            }
        }
        if (!nameplateComplete) {
            nameplate = nameplate.or(new NameplateValues(data.getProduct(), data.getManufacturer()));
        }
        data.setProduct(nameplate.product());
        data.setManufacturer(nameplate.manufacturer());
        if (softwareNameplatesComplete) {
            data.setAvailableFirmwareVersion(
                    FirmwareVersions.availableUpdate(softwareNameplates, resource.getFirmwareVersion()).orElse(null));
        }

        var changed = data.getUpdatedAt() == null || !before.equals(List.of(Optional.ofNullable(data.getProduct()),
                Optional.ofNullable(data.getManufacturer()), Optional.ofNullable(data.getAvailableFirmwareVersion())));
        if (changed) {
            data.setUpdatedAt(Instant.now());
            this.searchDataRepository.save(data);
        }
        return changed;
    }

    /** The descriptors, and the software nameplates already read in this run. */
    private record Source(Function<String, Optional<SubmodelDescriptor>> descriptors,
                          Map<String, Optional<Submodel>> softwareNameplates) {
        Source(Function<String, Optional<SubmodelDescriptor>> descriptors) {
            this(descriptors, new HashMap<>());
        }
    }

    private Optional<SubmodelDescriptor> findDescriptor(String submodelId) {
        return this.submodelRegistry.findSubmodelDescriptor(submodelId);
    }

    /** The submodel, from our own repository or from the server its descriptor names; empty if it cannot be read. */
    private Optional<Submodel> read(SubmodelDescriptor descriptor) {
        try {
            var endpoint = descriptor.getEndpoints() == null || descriptor.getEndpoints().isEmpty() ? null
                    : descriptor.getEndpoints().get(0).getProtocolInformation().getHref();
            if (AasClientSupport.isHostedInRepository(endpoint, this.submodelRepository.baseUrl())) {
                return this.submodelRepository.findSubmodel(descriptor.getId());
            }
            var config = new AasClientConfig("http://remote", this.authentication(endpoint), false,
                    Duration.ofSeconds(3), Duration.ofSeconds(10), AasClientSupport.API_VERSION, null);
            return Optional.ofNullable(SubmodelEndpoints.forDescriptor(descriptor, config).getSubmodel());
        } catch (Exception e) {
            LOG.warn("Submodel '{}' cannot be read: {}", descriptor.getId(), e.toString());
            return Optional.empty();
        }
    }

    /** Our token, only for the trusted hosts: the URL comes from the registry. */
    private AuthRequestInterceptor authentication(String endpoint) throws Exception {
        var host = endpoint == null ? null : URI.create(endpoint).getHost();
        var keycloak = this.keycloakServiceClient.getIfAvailable();
        return host != null && keycloak != null && this.trustedHosts.contains(host)
                ? new JwtAuthenticationTokenAuthRequestInterceptor(keycloak.getJwtAuthentication()) : null;
    }

    private static boolean isNameplate(SubmodelDescriptor descriptor) {
        return semanticId(descriptor).filter(NAMEPLATES::contains).isPresent();
    }

    private static boolean isSoftwareNameplate(SubmodelDescriptor descriptor) {
        return semanticId(descriptor).filter(IDTASubmodelTemplates.SOFTWARE_NAMEPLATE_SUBMODEL_SEMANTIC_ID::equals).isPresent();
    }

    private static Optional<String> semanticId(SubmodelDescriptor descriptor) {
        return Optional.ofNullable(descriptor.getSemanticId())
                .map(org.eclipse.digitaltwin.aas4j.v3.model.Reference::getKeys)
                .filter(keys -> !keys.isEmpty())
                .map(keys -> keys.get(0).getValue())
                .filter(Objects::nonNull);
    }

    // endregion
}
