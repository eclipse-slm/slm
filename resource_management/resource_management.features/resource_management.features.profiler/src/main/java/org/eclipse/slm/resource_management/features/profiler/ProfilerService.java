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
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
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
public class ProfilerService {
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

    public ProfilerService(
            ProfilerJpaRepository profilerJpaRepository,
            AnsibleJobSubmitter ansibleJobSubmitter,
            ResourceJpaRepository resourceJpaRepository,
            ExecutionTargetsLookupsFactory executionTargetsLookupsFactory
    ) {
        this.profilerJpaRepository = profilerJpaRepository;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.resourceJpaRepository = resourceJpaRepository;
        this.executionTargetsLookupsFactory = executionTargetsLookupsFactory;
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
            try {
                var job = this.ansibleJobSubmitter.submit(userToken, actionDto, resourceId, null, Map.of(), Map.of(),
                        correlation(profilerId, resourceId));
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
