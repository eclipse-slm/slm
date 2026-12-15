package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutRequest;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Calendar;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Create, preview, read and control rollouts. A rollout is visible to its creator and to admins; both may pause and
 * cancel it. Only the creator may resume it, because it runs on the creator's behalf (with the JWT of the resume
 * request).
 */
@Component
public class ServiceRolloutHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutHandler.class);

    private static final int MAX_ATTEMPTS = 3;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ServiceRolloutCredentials serviceRolloutCredentials;

    public ServiceRolloutHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 ServiceRolloutPlanner serviceRolloutPlanner,
                                 ServiceRolloutCredentials serviceRolloutCredentials) {
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.serviceRolloutCredentials = serviceRolloutCredentials;
    }

    public ServiceRollout preview(ServiceRolloutRequest request, JwtAuthenticationToken jwt) {
        return this.serviceRolloutPlanner.plan(request, jwt);
    }

    /** @throws ResponseStatusException 400 if no target would change */
    public ServiceRollout create(ServiceRolloutRequest request, JwtAuthenticationToken jwt) {
        var rollout = this.serviceRolloutPlanner.plan(request, jwt);
        if (rollout.getTargets().stream().noneMatch(t -> t.getState() == ServiceRolloutTargetState.PENDING)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No service instance to change (none selected, or all skipped, see the preview)");
        }
        rollout = this.serviceRolloutJpaRepository.save(rollout);
        this.serviceRolloutCredentials.store(rollout.getId(), jwt);
        LOG.info("Rollout [id='{}'] of service offering [id='{}'] created by user '{}': {} with {} target(s)",
                rollout.getId(), rollout.getServiceOfferingId(), rollout.getCreatedBy(), rollout.getMode(),
                rollout.getTargets().size());
        return rollout;
    }

    public List<ServiceRollout> list(UUID serviceOfferingId, JwtAuthenticationToken jwt) {
        var rollouts = KeycloakTokenUtil.isAdmin(jwt)
                ? this.serviceRolloutJpaRepository.findAllByOrderByCreatedDesc()
                : this.serviceRolloutJpaRepository.findByCreatedByOrderByCreatedDesc(KeycloakTokenUtil.getUserUuid(jwt));
        if (serviceOfferingId == null) {
            return rollouts;
        }
        return rollouts.stream().filter(r -> serviceOfferingId.equals(r.getServiceOfferingId())).toList();
    }

    public ServiceRollout get(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        var rollout = this.serviceRolloutJpaRepository.findById(id)
                .orElseThrow(() -> new ServiceRolloutNotFoundException(id));
        if (!isCreator(rollout, jwt) && !KeycloakTokenUtil.isAdmin(jwt)) {
            throw new ServiceRolloutNotFoundException(id);
        }
        return rollout;
    }

    public ServiceRollout pause(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        return this.change(id, jwt, rollout -> {
            if (rollout.getState() == ServiceRolloutState.PAUSED) {
                return;
            }
            if (rollout.getState() != ServiceRolloutState.PENDING && rollout.getState() != ServiceRolloutState.RUNNING) {
                throw conflict("Rollout in state " + rollout.getState() + " cannot be paused");
            }
            rollout.setState(ServiceRolloutState.PAUSED);
            rollout.setStateMessage("Paused by user");
        });
    }

    public ServiceRollout resume(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        var rollout = this.change(id, jwt, r -> {
            if (!isCreator(r, jwt)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Only the creator can resume a rollout, it runs on their behalf");
            }
            if (r.getState() != ServiceRolloutState.PAUSED) {
                throw conflict("Rollout in state " + r.getState() + " cannot be resumed");
            }
            r.setState(r.getStarted() == null ? ServiceRolloutState.PENDING : ServiceRolloutState.RUNNING);
            r.setStateMessage(null);
            r.setFailureBaseline(r.countTargets(ServiceRolloutTargetState.FAILED));
        });
        this.serviceRolloutCredentials.store(rollout.getId(), jwt);
        return rollout;
    }

    public ServiceRollout cancel(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        var rollout = this.change(id, jwt, r -> {
            if (r.getState() == ServiceRolloutState.CANCELLED) {
                return;
            }
            if (!r.getState().isActive()) {
                throw conflict("Rollout in state " + r.getState() + " cannot be cancelled");
            }
            r.setState(ServiceRolloutState.CANCELLED);
            r.setStateMessage("Cancelled by user");
            var now = Calendar.getInstance().getTime();
            for (var target : r.getTargets()) {
                if (target.getState() == ServiceRolloutTargetState.PENDING) {
                    target.setState(ServiceRolloutTargetState.SKIPPED);
                    target.setMessage(ServiceRolloutExecutor.MESSAGE_CANCELLED);
                    target.setFinishedAt(now);
                }
            }
            if (r.getTargets().stream().noneMatch(t -> t.getState() == ServiceRolloutTargetState.RUNNING)) {
                r.setFinished(now);
            }
        });
        this.serviceRolloutCredentials.discard(rollout.getId());
        return rollout;
    }

    /** Applies {@code change} to the current state of the rollout; retried on concurrent changes by the executor. */
    private ServiceRollout change(UUID id, JwtAuthenticationToken jwt, Consumer<ServiceRollout> change)
            throws ServiceRolloutNotFoundException {
        for (var attempt = 1; ; attempt++) {
            var rollout = this.get(id, jwt);
            change.accept(rollout);
            try {
                return this.serviceRolloutJpaRepository.save(rollout);
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw conflict("Rollout was changed concurrently, please retry");
                }
            }
        }
    }

    private static boolean isCreator(ServiceRollout rollout, JwtAuthenticationToken jwt) {
        return rollout.getCreatedBy() != null && rollout.getCreatedBy().equals(KeycloakTokenUtil.getUserUuid(jwt));
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
