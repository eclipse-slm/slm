package org.eclipse.slm.resource_management.common.target_runtime;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.resource_management.common.resources.ResourceEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Keeps the target runtime of every resource (table {@code target_runtimes}, the source of the submodel
 * {@code TargetRuntime}) and selects runner images for Ansible actions with image variants.
 */
@Service
public class TargetRuntimeService {

    private static final Logger LOG = LoggerFactory.getLogger(TargetRuntimeService.class);
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final TargetRuntimeJpaRepository repository;
    private final ResourceJpaRepository resources;
    private final ObjectProvider<TargetRuntimeProbe> probe;
    private final Clock clock;

    @Autowired
    public TargetRuntimeService(TargetRuntimeJpaRepository repository, ResourceJpaRepository resources,
                                ObjectProvider<TargetRuntimeProbe> probe) {
        this(repository, resources, probe, Clock.systemUTC());
    }

    TargetRuntimeService(TargetRuntimeJpaRepository repository, ResourceJpaRepository resources,
                         ObjectProvider<TargetRuntimeProbe> probe, Clock clock) {
        this.repository = repository;
        this.resources = resources;
        this.probe = probe;
        this.clock = clock;
    }

    /**
     * Stores the probe result of the resource, replacing an earlier one. Ignored if the resource does not exist (any
     * more).
     *
     * @return the stored target runtime, empty if ignored
     */
    @Transactional
    public Optional<TargetRuntime> store(UUID resourceId, Submodel submodel) {
        if (!resources.existsById(resourceId)) {
            LOG.warn("Ignoring target runtime of unknown resource [id='{}']", resourceId);
            return Optional.empty();
        }
        var runtime = TargetRuntimeSubmodel.parse(resourceId, submodel, Instant.now(clock));
        var entity = repository.findById(resourceId).orElseGet(TargetRuntimeEntity::new);
        entity.setResourceId(resourceId);
        entity.setPythonInterpreters(JSON.writeValueAsString(runtime.pythonInterpreters()));
        entity.setOsId(runtime.osId());
        entity.setOsVersionId(runtime.osVersionId());
        entity.setOsPrettyName(runtime.osPrettyName());
        entity.setArchitecture(runtime.architecture());
        entity.setInitSystem(runtime.initSystem());
        entity.setSystemdVersion(runtime.systemdVersion());
        entity.setProbedAt(runtime.probedAt());
        repository.save(entity);
        LOG.info("Stored target runtime of resource [id='{}']: python {}, os {} {}, init {}", resourceId,
                runtime.pythonVersions(), runtime.osId(), runtime.osVersionId(), runtime.initSystem());
        return Optional.of(runtime);
    }

    @Transactional(readOnly = true)
    public Optional<TargetRuntime> find(UUID resourceId) {
        return repository.findById(resourceId).map(TargetRuntimeService::toModel);
    }

    /**
     * Selects the runner image of an action for the resources (see {@link ImageSelector}).
     *
     * @param image       the action's own image
     * @param variants    the action's image variants
     * @param resourceIds the targets of the job (empty if it connects to no host)
     */
    @Transactional(readOnly = true)
    public ImageSelection select(String image, List<ImageVariant> variants, Collection<UUID> resourceIds) {
        if (variants == null || variants.isEmpty()) {
            return ImageSelector.select(image, variants, List.of(), List.of());
        }
        var runtimes = new ArrayList<TargetRuntime>();
        var notProfiled = new ArrayList<UUID>();
        for (var resourceId : resourceIds) {
            find(resourceId).ifPresentOrElse(runtimes::add, () -> notProfiled.add(resourceId));
        }
        return ImageSelector.select(image, variants, runtimes, notProfiled);
    }

    /**
     * Like {@link #select}, and if a target is not profiled yet, starts the probe on the targets without target
     * runtime, so that the user can retry once it is done.
     */
    public ImageSelection selectOrProbe(String image, List<ImageVariant> variants, Collection<UUID> resourceIds,
                                        JwtAuthenticationToken jwt) {
        var selection = select(image, variants, resourceIds);
        if (selection.status() == ImageSelection.Status.NOT_PROFILED) {
            for (var resourceId : resourceIds) {
                if (find(resourceId).isEmpty()) {
                    startProbe(resourceId, jwt);
                }
            }
        }
        return selection;
    }

    /**
     * Starts the probe on the resource (see {@link TargetRuntimeProbe}).
     *
     * @return the number of started jobs (0 if no probe profiler exists)
     */
    public int startProbe(UUID resourceId, JwtAuthenticationToken jwt) {
        var available = probe.getIfAvailable();
        if (available == null) {
            LOG.warn("No target runtime probe available, resource [id='{}'] is not probed", resourceId);
            return 0;
        }
        return available.probe(resourceId, jwt);
    }

    /** The target runtime goes with the resource. */
    @EventListener
    @Transactional
    public void onResourceEvent(ResourceEvent event) {
        if (event.isDelete() && repository.existsById(event.getResourceId())) {
            repository.deleteById(event.getResourceId());
        }
    }

    static TargetRuntime toModel(TargetRuntimeEntity entity) {
        List<TargetRuntime.PythonInterpreter> interpreters = List.of();
        if (entity.getPythonInterpreters() != null && !entity.getPythonInterpreters().isBlank()) {
            try {
                interpreters = JSON.readValue(entity.getPythonInterpreters(),
                        new TypeReference<List<TargetRuntime.PythonInterpreter>>() { });
            } catch (RuntimeException e) {
                LOG.warn("Stored Python interpreters of resource [id='{}'] are unreadable", entity.getResourceId());
            }
        }
        return new TargetRuntime(entity.getResourceId(), interpreters, entity.getOsId(), entity.getOsVersionId(),
                entity.getOsPrettyName(), entity.getArchitecture(), entity.getInitSystem(), entity.getSystemdVersion(),
                entity.getProbedAt());
    }
}
