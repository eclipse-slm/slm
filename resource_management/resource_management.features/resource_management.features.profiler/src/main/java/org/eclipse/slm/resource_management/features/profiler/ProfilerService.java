package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.actions.AnsibleActionValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class ProfilerService {
    private static final Logger LOG = LoggerFactory.getLogger(ProfilerService.class);

    /** Correlation type of profiler jobs; their job events are ignored (fire and forget). */
    public static final String CORRELATION_TYPE = "PROFILER_RUN";

    private final ProfilerJpaRepository profilerJpaRepository;
    private final AnsibleJobSubmitter ansibleJobSubmitter;

    public ProfilerService(
            ProfilerJpaRepository profilerJpaRepository,
            AnsibleJobSubmitter ansibleJobSubmitter
    ) {
        this.profilerJpaRepository = profilerJpaRepository;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
    }

    /**
     * Validates the profiler's action and stores the profiler.
     *
     * @throws org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException if the action is
     *                                                                                               invalid (HTTP 400)
     */
    public Profiler createProfiler(Profiler profiler) {
        if (profiler.getAction() instanceof AnsibleAction action) {
            AnsibleActionValidator.validate("profiler action", action.getRepo(), action.getRef(),
                    action.getPlaybook(), action.getConnectionTypes(), action.getTimeoutMinutes());
        }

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
     * Starts the profiler's action as job of the ansible_service. The result is not awaited (fire and forget).
     * Unknown profilers are ignored.
     *
     * @throws ProfilerRunRejectedException if the ansible_service rejected the job; an unknown outcome (the job may
     *                                      exist) is logged and treated as accepted, never re-submitted
     */
    public void runProfilerAction(UUID profilerId, JwtAuthenticationToken jwtAuthenticationToken) {
        Optional<Profiler> optionalProfiler = getProfiler(profilerId);

        if (optionalProfiler.isEmpty())
            return;

        Profiler profiler = optionalProfiler.get();

        if (!(profiler.getAction() instanceof AnsibleAction action)) {
            return;
        }

        var correlation = new JobCorrelation(CORRELATION_TYPE, profilerId.toString());
        try {
            var job = this.ansibleJobSubmitter.submit(KeycloakTokenUtil.getToken(jwtAuthenticationToken),
                    action.toDto(), null, null, Map.of(), Map.of(), correlation);
            LOG.info("Started ansible job [id='{}'] for profiler [id='{}']", job.id(), profilerId);
        } catch (AnsibleJobRejectedException e) {
            if (e.isOutcomeUnknown()) {
                LOG.warn("Profiler [id='{}']: {}. The job may have been started; it is not submitted again.",
                        profilerId, e.getMessage());
                return;
            }
            LOG.warn("Profiler [id='{}']: {}", profilerId, e.getMessage());
            throw ProfilerRunRejectedException.of(profilerId, e);
        }
    }

    public void deleteProfiler(UUID profilerId) {
        Optional<Profiler> optionalProfiler = profilerJpaRepository.findById(profilerId);

        if (optionalProfiler.isEmpty())
            return;

        profilerJpaRepository.deleteById(profilerId);
    }
}
