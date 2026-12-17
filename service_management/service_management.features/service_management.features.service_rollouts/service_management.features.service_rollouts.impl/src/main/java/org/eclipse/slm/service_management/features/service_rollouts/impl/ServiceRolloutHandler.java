package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutPage;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutRequest;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Create, preview, read and control rollouts. Creating a rollout creates one change request for the whole rollout
 * (action ROLLOUT, see {@link ServiceRolloutChangeRequestActionHandler}); the rollout waits in
 * {@code PENDING_APPROVAL} until the change request is executed. A rollout is visible to its creator and to admins;
 * both may pause, resume and cancel it (it runs as the SLM itself, on behalf of the approver of its change request, not with a user token).
 * Other users who can access at least one target instance (instance access check of the service management) see the
 * rollout read-only, with those targets only.
 */
@Component
public class ServiceRolloutHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutHandler.class);

    private static final int MAX_ATTEMPTS = 3;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ChangeRequestProposals changeRequestProposals;

    private final ChangeRequestCompletion changeRequestCompletion;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceRolloutGates gates;

    /** Upper bound of the page size of {@link #list}. */
    private final int maxPageSize;

    private final Clock clock;

    @Autowired
    public ServiceRolloutHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 ServiceRolloutPlanner serviceRolloutPlanner,
                                 ChangeRequestProposals changeRequestProposals,
                                 ChangeRequestCompletion changeRequestCompletion,
                                 ServiceInstancesHandler serviceInstancesHandler,
                                 ServiceRolloutGates gates,
                                 @Value("${service-management.rollouts.max-page-size:100}") int maxPageSize) {
        this(serviceRolloutJpaRepository, serviceRolloutPlanner, changeRequestProposals, changeRequestCompletion,
                serviceInstancesHandler, gates, maxPageSize, Clock.systemUTC());
    }

    ServiceRolloutHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                          ServiceRolloutPlanner serviceRolloutPlanner,
                          ChangeRequestProposals changeRequestProposals,
                          ChangeRequestCompletion changeRequestCompletion,
                          ServiceInstancesHandler serviceInstancesHandler,
                          ServiceRolloutGates gates,
                          int maxPageSize,
                          Clock clock) {
        this.clock = clock;
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.changeRequestProposals = changeRequestProposals;
        this.changeRequestCompletion = changeRequestCompletion;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.gates = gates;
        this.maxPageSize = maxPageSize;
    }

    public ServiceRollout preview(ServiceRolloutRequest request, JwtAuthenticationToken jwt) {
        return this.serviceRolloutPlanner.plan(request, jwt);
    }

    /**
     * Plans the rollout, stores it in {@code PENDING_APPROVAL} and proposes its change request with the caller's
     * token (approval rules of the risk class; a rollback to the previous versions needs no approval). If the change
     * request is approved right away and executed on approval, the rollout is already {@code PENDING} on return.
     *
     * @throws ResponseStatusException 400 if no target would change, 409 if no target can change without violating
     *                                 dependencies between service offerings (enforcement ENFORCE); errors of the change request (e.g. 403 for a
     *                                 risk class closed to agents) are passed on and the rollout is not kept
     */
    public ServiceRollout create(ServiceRolloutRequest request, JwtAuthenticationToken jwt) {
        var rollout = this.serviceRolloutPlanner.plan(request, jwt);
        var pending = rollout.countTargets(ServiceRolloutTargetState.PENDING);
        if (pending == 0 && rollout.getTargets().stream().anyMatch(ServiceRolloutPlanner::skippedForDependencies)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No service instance can be changed without "
                    + "violating dependencies between service offerings (see the messages of the targets in the "
                    + "preview)");
        }
        if (pending == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No service instance to change (none selected, or all skipped, see the preview)");
        }
        rollout.setState(ServiceRolloutState.PENDING_APPROVAL);
        rollout = this.serviceRolloutJpaRepository.save(rollout);
        var rolloutId = rollout.getId();
        UUID changeRequestId;
        try {
            changeRequestId = this.changeRequestProposals.propose(this.changeRequestOf(rollout, pending), jwt).id();
        } catch (RuntimeException e) {
            // nothing was started: the rollout without change request is not kept
            this.serviceRolloutJpaRepository.deleteById(rolloutId);
            throw e;
        }
        rollout = this.linkChangeRequest(rolloutId, changeRequestId);
        LOG.info("Rollout [id='{}'] of service offering [id='{}'] created by user '{}': {} with {} target(s), change "
                        + "request [id='{}'], {}", rollout.getId(), rollout.getServiceOfferingId(),
                rollout.getCreatedBy(), rollout.getMode(), rollout.getTargets().size(), changeRequestId,
                rollout.getState());
        return this.fullView(rollout, jwt);
    }

    /** The change request for the rollout: one for all targets, its content is resolved from the stored rollout. */
    private ChangeRequestCreateRequest changeRequestOf(ServiceRollout rollout, int targets) {
        var offering = this.serviceRolloutPlanner.getOffering(rollout.getServiceOfferingId());
        var what = switch (rollout.getMode()) {
            case UPDATE_TO_VERSION -> "update to version "
                    + ServiceRolloutPlanner.versionLabel(offering, rollout.getTargetServiceOfferingVersionId());
            case ROLLBACK_TO_VERSION -> "rollback to version "
                    + ServiceRolloutPlanner.versionLabel(offering, rollout.getTargetServiceOfferingVersionId());
            case ROLLBACK_TO_PREVIOUS -> "rollback to the previous versions";
        };
        var title = "Rollout of " + offering.getName() + ": " + what + " (" + targets + " service instance"
                + (targets == 1 ? "" : "s") + ")";
        var description = (rollout.getReason() == null || rollout.getReason().isBlank() ? "" : rollout.getReason() + "\n\n")
                + "Rollout " + rollout.getId() + ": " + targets + " service instance(s), at most "
                + rollout.getMaxParallel() + " at a time, pauses after " + rollout.getMaxFailures()
                + " failed target(s) or an automatic rollback.";
        var toVersion = rollout.getMode() == ServiceRolloutMode.ROLLBACK_TO_PREVIOUS ? null
                : rollout.getTargetServiceOfferingVersionId();
        return new ChangeRequestCreateRequest(title, description, ChangeRequestAction.ROLLOUT, null, null,
                rollout.getId().toString(), null, rollout.getServiceOfferingId(), toVersion, null, null, null, null,
                null, null, null, null, null, null);
    }

    /** Records the change request on the rollout (the execution may have recorded it already). */
    private ServiceRollout linkChangeRequest(UUID rolloutId, UUID changeRequestId) {
        for (var attempt = 1; ; attempt++) {
            var rollout = this.serviceRolloutJpaRepository.findById(rolloutId)
                    .orElseThrow(() -> conflict("Rollout [" + rolloutId + "] was removed"));
            if (changeRequestId.equals(rollout.getChangeRequestId())) {
                return rollout;
            }
            rollout.setChangeRequestId(changeRequestId);
            try {
                return this.serviceRolloutJpaRepository.save(rollout);
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    /**
     * The rollouts visible to the user, newest first: admins all, others those they created or with a target instance
     * they can access.
     *
     * @throws ResponseStatusException 400 for a negative page or a size outside 1 to the configured maximum
     */
    public ServiceRolloutPage list(UUID serviceOfferingId, int page, int size, JwtAuthenticationToken jwt) {
        if (page < 0 || size < 1 || size > this.maxPageSize) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "page must be at least 0 and size between 1 and " + this.maxPageSize);
        }
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "created"));
        if (KeycloakTokenUtil.isAdmin(jwt)) {
            var rollouts = this.serviceRolloutJpaRepository.findAllOfOffering(serviceOfferingId, pageable);
            return new ServiceRolloutPage(rollouts.map(r -> this.fullView(r, jwt)).getContent(), page, size,
                    rollouts.getTotalElements());
        }
        var accessible = this.accessibleServiceInstanceIds(jwt);
        // "in ()" is not valid SQL: without accessible instances, match no target
        var ids = accessible.isEmpty() ? Set.of(new UUID(0, 0)) : accessible;
        var rollouts = this.serviceRolloutJpaRepository.findVisible(serviceOfferingId,
                KeycloakTokenUtil.getUserUuid(jwt), ids, pageable);
        return new ServiceRolloutPage(rollouts.map(r -> this.view(r, jwt, accessible)).getContent(), page, size,
                rollouts.getTotalElements());
    }

    /**
     * The rollout as the user may see it: in full for its creator and admins, with the accessible targets only for
     * users who can access at least one target instance.
     *
     * @throws ServiceRolloutNotFoundException also if the user may not see the rollout
     */
    public ServiceRollout get(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        var rollout = this.serviceRolloutJpaRepository.findById(id)
                .orElseThrow(() -> new ServiceRolloutNotFoundException(id));
        if (canControl(rollout, jwt)) {
            return this.fullView(rollout, jwt);
        }
        var restricted = this.view(rollout, jwt, this.accessibleServiceInstanceIds(jwt));
        if (restricted.getTargets().isEmpty()) {
            throw new ServiceRolloutNotFoundException(id);
        }
        return restricted;
    }

    private ServiceRollout fullView(ServiceRollout rollout, JwtAuthenticationToken jwt) {
        rollout.setHiddenTargets(0);
        rollout.setCanControl(true);
        rollout.setCanResume(true);
        return rollout;
    }

    private ServiceRollout view(ServiceRollout rollout, JwtAuthenticationToken jwt, Set<UUID> accessible) {
        if (canControl(rollout, jwt)) {
            return this.fullView(rollout, jwt);
        }
        // a copy: the targets of the stored rollout are not touched
        return rollout.restrictedTo(rollout.getTargets().stream()
                .filter(t -> accessible.contains(t.getServiceInstanceId()))
                .toList());
    }

    /** Ids of the service instances the user can access (the access check of the service instances). */
    private Set<UUID> accessibleServiceInstanceIds(JwtAuthenticationToken jwt) {
        return this.serviceInstancesHandler.getServiceInstancesOfUser(jwt).stream()
                .map(ServiceInstance::getId)
                .collect(Collectors.toSet());
    }

    public ServiceRollout pause(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        return this.change(id, jwt, rollout -> {
            if (rollout.getState() == ServiceRolloutState.PAUSED) {
                return;
            }
            if (rollout.getState() != ServiceRolloutState.PENDING && rollout.getState() != ServiceRolloutState.RUNNING) {
                // PENDING_APPROVAL: nothing runs yet, the change request decides (or cancel)
                throw conflict("Rollout in state " + rollout.getState() + " cannot be paused");
            }
            rollout.pause("Paused by user", Date.from(this.clock.instant()));
            // jobs that wait for the production window are cancelled right away, their targets are pending again
            this.gates.releaseWaitingTargets(rollout, true);
        });
    }

    /** Creator or admin: the targets keep running as the SLM on behalf of the approver, within the change request. */
    public ServiceRollout resume(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        return this.change(id, jwt, r -> {
            if (r.getState() != ServiceRolloutState.PAUSED) {
                throw conflict("Rollout in state " + r.getState() + " cannot be resumed");
            }
            r.setState(r.getStarted() == null ? ServiceRolloutState.PENDING : ServiceRolloutState.RUNNING);
            r.setStateMessage(null);
            r.setPausedAt(null);
            r.setFailureBaseline(r.countTargets(ServiceRolloutTargetState.FAILED));
        });
    }

    /**
     * Cancels the rollout: pending targets are skipped, running ones are tracked until they end. A rollout waiting for
     * approval withdraws its change request; the change request of a started rollout completes (failed) once no
     * target runs any more.
     */
    public ServiceRollout cancel(UUID id, JwtAuthenticationToken jwt) throws ServiceRolloutNotFoundException {
        var previous = new ServiceRolloutState[1];
        var rollout = this.change(id, jwt, r -> {
            previous[0] = r.getState();
            if (r.getState() == ServiceRolloutState.CANCELLED) {
                return;
            }
            if (!r.getState().isActive()) {
                throw conflict("Rollout in state " + r.getState() + " cannot be cancelled");
            }
            r.setState(ServiceRolloutState.CANCELLED);
            r.setStateMessage("Cancelled by user");
            var now = Date.from(this.clock.instant());
            for (var target : r.getTargets()) {
                if (target.getState() == ServiceRolloutTargetState.PENDING) {
                    target.setState(ServiceRolloutTargetState.SKIPPED);
                    target.setMessage(ServiceRolloutExecutor.MESSAGE_CANCELLED);
                    target.setFinishedAt(now);
                }
            }
            // jobs that wait for the production window are cancelled; running ones are tracked until they end
            this.gates.cancelWaitingTargets(r, ServiceRolloutExecutor.MESSAGE_CANCELLED, now);
            if (r.countStartedTargets() == 0) {
                r.setFinished(now);
            }
        });
        if (previous[0] == ServiceRolloutState.PENDING_APPROVAL && rollout.getChangeRequestId() != null) {
            this.withdrawChangeRequest(rollout, jwt);
        } else if (previous[0] != ServiceRolloutState.CANCELLED) {
            ServiceRolloutExecutor.reportEnd(this.changeRequestCompletion, rollout);
        }
        return rollout;
    }

    private void withdrawChangeRequest(ServiceRollout rollout, JwtAuthenticationToken jwt) {
        try {
            this.changeRequestProposals.withdraw(rollout.getChangeRequestId(), jwt);
        } catch (RuntimeException e) {
            // e.g. decided meanwhile: its execution finds the rollout cancelled and fails
            LOG.warn("Rollout [id='{}']: change request [id='{}'] not withdrawn ({})", rollout.getId(),
                    rollout.getChangeRequestId(), e.getClass().getSimpleName());
        }
    }

    /** Applies {@code change} to the current state of the rollout; retried on concurrent changes by the executor. */
    private ServiceRollout change(UUID id, JwtAuthenticationToken jwt, Consumer<ServiceRollout> change)
            throws ServiceRolloutNotFoundException {
        for (var attempt = 1; ; attempt++) {
            var rollout = this.serviceRolloutJpaRepository.findById(id)
                    .orElseThrow(() -> new ServiceRolloutNotFoundException(id));
            if (!canControl(rollout, jwt)) {
                if (this.view(rollout, jwt, this.accessibleServiceInstanceIds(jwt)).getTargets().isEmpty()) {
                    throw new ServiceRolloutNotFoundException(id);
                }
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Only the creator of a rollout and admins can control it");
            }
            change.accept(rollout);
            try {
                return this.fullView(this.serviceRolloutJpaRepository.save(rollout), jwt);
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw conflict("Rollout was changed concurrently, please retry");
                }
            }
        }
    }

    private static boolean canControl(ServiceRollout rollout, JwtAuthenticationToken jwt) {
        return isCreator(rollout, jwt) || KeycloakTokenUtil.isAdmin(jwt);
    }

    private static boolean isCreator(ServiceRollout rollout, JwtAuthenticationToken jwt) {
        return rollout.getCreatedBy() != null && rollout.getCreatedBy().equals(KeycloakTokenUtil.getUserUuid(jwt));
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
