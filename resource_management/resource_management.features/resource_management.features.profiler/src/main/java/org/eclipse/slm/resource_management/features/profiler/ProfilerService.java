package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.actions.AnsibleActionValidator;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsLookupsFactory;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsResolver;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsSelector;
import org.eclipse.slm.resource_management.common.execution_targets.ResourceAddress;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessAddedEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeProbe;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class ProfilerService implements TargetRuntimeProbe {
    private static final Logger LOG = LoggerFactory.getLogger(ProfilerService.class);

    /**
     * Correlation type of profiler jobs. The correlation id is {@code <profilerId>:<resourceId>}; the results are
     * applied by {@link org.eclipse.slm.resource_management.features.profiler.jobs.ProfilerJobEventHandler}.
     */
    public static final String CORRELATION_TYPE = "PROFILER_RUN";

    private final ProfilerJpaRepository profilerJpaRepository;
    private final AnsibleJobSubmitter ansibleJobSubmitter;
    private final ResourceJpaRepository resourceJpaRepository;
    private final ExecutionTargetsLookupsFactory executionTargetsLookupsFactory;
    private final TargetRuntimeService targetRuntimeService;

    public ProfilerService(
            ProfilerJpaRepository profilerJpaRepository,
            AnsibleJobSubmitter ansibleJobSubmitter,
            ResourceJpaRepository resourceJpaRepository,
            ExecutionTargetsLookupsFactory executionTargetsLookupsFactory,
            TargetRuntimeService targetRuntimeService
    ) {
        this.profilerJpaRepository = profilerJpaRepository;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.resourceJpaRepository = resourceJpaRepository;
        this.executionTargetsLookupsFactory = executionTargetsLookupsFactory;
        this.targetRuntimeService = targetRuntimeService;
    }

    /** Correlation of the job of {@code profilerId} on {@code resourceId}. */
    public static JobCorrelation correlation(UUID profilerId, UUID resourceId) {
        return new JobCorrelation(CORRELATION_TYPE, profilerId + ":" + resourceId);
    }

    /**
     * Validates the profiler's action and stores the profiler.
     *
     * @throws org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException if the action is
     *                                                                                               invalid (HTTP 400)
     * @throws org.springframework.web.server.ResponseStatusException (HTTP 422) if the playbook contract is missing or
     *                                                                not supported
     */
    public Profiler createProfiler(Profiler profiler) {
        if (profiler.getAction() instanceof AnsibleAction action) {
            AnsibleActionValidator.validate("profiler action", action.getRepo(), action.getRef(),
                    action.getPlaybook(), action.getConnectionTypes(), action.getTimeoutMinutes());
            AnsibleActionValidator.validateImages("profiler action", action.getImages());
        }
        ProfilerPlaybookContract.validate(profiler.getName(), profiler.getPlaybookContract(), profiler.getAction());

        return profilerJpaRepository.save(profiler);
    }

    /**
     * Replaces the profiler with the given id by the given profiler. The action must be an {@link AnsibleAction} and is
     * validated like on creation; there are no external resources to synchronise.
     *
     * @throws ProfilerNotFoundException    if the profiler does not exist (HTTP 404)
     * @throws ProfilerBadRequestException  if the action is not an AnsibleAction (HTTP 400)
     * @throws org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException if the action is
     *                                                                                               invalid (HTTP 400)
     */
    public Profiler updateProfiler(UUID profilerId, Profiler profiler) {
        profilerJpaRepository.findById(profilerId)
                .orElseThrow(() -> new ProfilerNotFoundException(profilerId));

        if (!(profiler.getAction() instanceof AnsibleAction action)) {
            throw new ProfilerBadRequestException("Action of profiler must be of type " + AnsibleAction.class.getSimpleName());
        }
        AnsibleActionValidator.validate("profiler action", action.getRepo(), action.getRef(),
                action.getPlaybook(), action.getConnectionTypes(), action.getTimeoutMinutes());
        AnsibleActionValidator.validateImages("profiler action", action.getImages());
        ProfilerPlaybookContract.validate(profiler.getName(), profiler.getPlaybookContract(), action);

        profiler.setId(profilerId);
        return profilerJpaRepository.save(profiler);
    }

    public List<Profiler> getProfiler() {
        return profilerJpaRepository.findAll();
    }

    public Optional<Profiler> getProfiler(UUID profilerId) {
        return profilerJpaRepository.findById(profilerId);
    }

    /**
     * Starts all profilers. Every profiler is attempted; the first rejection is thrown afterwards.
     *
     * @throws ProfilerRunRejectedException if the ansible_service rejected the job of at least one profiler
     */
    public void runAllProfilerAction(JwtAuthenticationToken jwtAuthenticationToken) {
        ProfilerRunRejectedException firstRejection = null;
        for (var profiler : getProfiler()) {
            try {
                runProfilerAction(profiler.getId(), jwtAuthenticationToken);
            } catch (ProfilerRunRejectedException e) {
                if (firstRejection == null) {
                    firstRejection = e;
                }
            }
        }
        if (firstRejection != null) {
            throw firstRejection;
        }
    }

    /**
     * Starts the profiler's action as jobs of the ansible_service: one job per resource that has a remote access
     * matching the action's connection types (same selection as the execution targets of the ansible_service, looked
     * up with the caller's identity). The results are not awaited; {@code ProfilerJobEventHandler} stores the returned
     * submodels. Every resource is attempted; the first rejection is thrown afterwards. Unknown profilers and
     * profilers without Ansible action are ignored.
     *
     * @throws ProfilerRunRejectedException if the ansible_service rejected the job of at least one resource; an unknown
     *                                      outcome (the job may exist) is logged and treated as accepted, never
     *                                      re-submitted
     */
    public void runProfilerAction(UUID profilerId, JwtAuthenticationToken jwtAuthenticationToken) {
        Optional<Profiler> optionalProfiler = getProfiler(profilerId);

        if (optionalProfiler.isEmpty())
            return;

        Profiler profiler = optionalProfiler.get();

        if (!(profiler.getAction() instanceof AnsibleAction action)) {
            return;
        }

        var actionDto = action.toDto();
        var targets = targetResources(actionDto.connectionTypes(), jwtAuthenticationToken);
        if (targets.isEmpty()) {
            LOG.info("Profiler [id='{}']: no resource with a remote access of type {}, nothing to run", profilerId,
                    actionDto.connectionTypes());
            return;
        }

        var userToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        ProfilerRunRejectedException firstRejection = null;
        for (var resourceId : targets) {
            var selection = this.targetRuntimeService.select(action.getImage(), action.getImages(), List.of(resourceId));
            if (!selection.isRunnable()) {
                LOG.info("Profiler [id='{}']: skipping resource [id='{}']: {}", profilerId, resourceId,
                        selection.message());
                continue;
            }
            try {
                var job = this.ansibleJobSubmitter.submit(userToken, action.toDto(null, selection.image()), resourceId,
                        null, Map.of(), Map.of(), correlation(profilerId, resourceId));
                LOG.info("Started ansible job [id='{}'] for profiler [id='{}'] on resource [id='{}']", job.id(),
                        profilerId, resourceId);
            } catch (AnsibleJobRejectedException e) {
                if (e.isOutcomeUnknown()) {
                    LOG.warn("Profiler [id='{}'], resource [id='{}']: {}. The job may have been started; it is not "
                            + "submitted again.", profilerId, resourceId, e.getMessage());
                    continue;
                }
                LOG.warn("Profiler [id='{}'], resource [id='{}']: {}", profilerId, resourceId, e.getMessage());
                if (firstRejection == null) {
                    firstRejection = ProfilerRunRejectedException.of(profilerId, e);
                }
            }
        }
        if (firstRejection != null) {
            throw firstRejection;
        }
    }

    /**
     * Runs the profilers marked with {@link ProfilerTrigger#REMOTE_ACCESS_ADDED} on the resource whose remote access was
     * added, asynchronously and with the identity of the caller who added it.
     */
    @Async
    @EventListener
    public void onRemoteAccessAdded(RemoteAccessAddedEvent event) {
        if (event.jwt() == null) {
            LOG.info("Remote access [id='{}'] of resource [id='{}'] was added without user token, no probe started",
                    event.remoteAccessId(), event.resourceId());
            return;
        }
        this.probe(event.resourceId(), event.jwt());
    }

    /**
     * Starts the profilers marked with {@link ProfilerTrigger#REMOTE_ACCESS_ADDED} (read-only probes such as the target
     * runtime probe) on one resource, if it has a matching remote access.
     *
     * <p>Intentionally not checked by the operator / change control guard of the public {@code run*} methods: it runs
     * only the probe profilers, which only read the target, as a side effect of a change the caller was allowed to make
     * (adding a remote access) or on an explicit probe request for a resource the caller may read. The public
     * {@code run*} methods must never be routed through it.
     *
     * @return the number of started jobs
     */
    @Override
    public int probe(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        var probes = getProfiler().stream()
                .filter(profiler -> profiler.getRunOn().contains(ProfilerTrigger.REMOTE_ACCESS_ADDED))
                .filter(profiler -> profiler.getAction() instanceof AnsibleAction)
                .toList();
        if (probes.isEmpty()) {
            LOG.info("No profiler runs on {}, resource [id='{}'] is not probed", ProfilerTrigger.REMOTE_ACCESS_ADDED,
                    resourceId);
            return 0;
        }
        ExecutionTargetsResolver.Lookups lookups;
        try {
            lookups = this.executionTargetsLookupsFactory.create(jwtAuthenticationToken);
        } catch (RuntimeException e) {
            LOG.warn("Probe of resource [id='{}'] not started, lookups failed ({})", resourceId,
                    e.getClass().getSimpleName());
            return 0;
        }
        var userToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var started = 0;
        for (var profiler : probes) {
            var action = (AnsibleAction) profiler.getAction();
            var actionDto = action.toDto();
            if (!hasMatchingHost(resourceId, actionDto.connectionTypes(), lookups)) {
                LOG.info("Probe profiler [id='{}']: resource [id='{}'] has no remote access of type {}",
                        profiler.getId(), resourceId, actionDto.connectionTypes());
                continue;
            }
            var selection = this.targetRuntimeService.select(action.getImage(), action.getImages(), List.of(resourceId));
            if (!selection.isRunnable()) {
                LOG.warn("Probe profiler [id='{}'] cannot run on resource [id='{}']: {}", profiler.getId(), resourceId,
                        selection.message());
                continue;
            }
            try {
                var job = this.ansibleJobSubmitter.submit(userToken, action.toDto(null, selection.image()), resourceId,
                        null, Map.of(), Map.of(), correlation(profiler.getId(), resourceId));
                LOG.info("Started ansible job [id='{}'] of probe profiler [id='{}'] on resource [id='{}']", job.id(),
                        profiler.getId(), resourceId);
                started++;
            } catch (AnsibleJobRejectedException e) {
                LOG.warn("Probe profiler [id='{}'], resource [id='{}']: {}", profiler.getId(), resourceId,
                        e.getMessage());
                if (e.isOutcomeUnknown()) {
                    started++;
                }
            } catch (RuntimeException e) {
                LOG.warn("Probe profiler [id='{}'], resource [id='{}'] not started ({})", profiler.getId(), resourceId,
                        e.getClass().getSimpleName());
            }
        }
        return started;
    }

    /**
     * Resources a profiler runs on: every resource with an address and a remote access matching
     * {@code connectionTypes}, in a stable order. Resources whose lookup fails (e.g. not accessible for the caller)
     * are skipped.
     */
    List<UUID> targetResources(Set<String> connectionTypes, JwtAuthenticationToken jwtAuthenticationToken) {
        var resources = this.resourceJpaRepository.findAll();
        if (resources.isEmpty()) {
            return List.of();
        }
        var lookups = this.executionTargetsLookupsFactory.create(jwtAuthenticationToken);
        return resources.stream()
                .map(BasicResource::getId)
                .sorted(Comparator.comparing(UUID::toString))
                .filter(resourceId -> hasMatchingHost(resourceId, connectionTypes, lookups))
                .toList();
    }

    private static boolean hasMatchingHost(UUID resourceId, Set<String> connectionTypes,
                                           ExecutionTargetsResolver.Lookups lookups) {
        try {
            var address = lookups.resourceAddress(resourceId).flatMap(ResourceAddress::preferred);
            if (address.isEmpty()) {
                return false;
            }
            return !ExecutionTargetsSelector.forResource(resourceId, address.get(), lookups.remoteAccesses(resourceId),
                    connectionTypes).isEmpty();
        } catch (RuntimeException e) {
            LOG.warn("Profiler: skipping resource [id='{}'], its remote access could not be looked up ({})", resourceId,
                    e.getClass().getSimpleName());
            return false;
        }
    }

    public void deleteProfiler(UUID profilerId) {
        Optional<Profiler> optionalProfiler = profilerJpaRepository.findById(profilerId);

        if (optionalProfiler.isEmpty())
            return;

        profilerJpaRepository.deleteById(profilerId);
    }
}
