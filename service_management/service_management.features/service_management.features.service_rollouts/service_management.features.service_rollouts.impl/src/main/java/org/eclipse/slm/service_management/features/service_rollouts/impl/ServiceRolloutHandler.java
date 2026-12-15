package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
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
 * Create, preview, read and control rollouts. A rollout is visible to its creator and to admins; both may pause and
 * cancel it. Only the creator may resume it, because it runs on the creator's behalf (with the JWT of the resume
 * request). Other users who can access at least one target instance (instance access check of the service management)
 * see the rollout read-only, with those targets only.
 */
@Component
public class ServiceRolloutHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutHandler.class);

    private static final int MAX_ATTEMPTS = 3;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ServiceRolloutCredentials serviceRolloutCredentials;

    private final ServiceInstancesHandler serviceInstancesHandler;

    /** Upper bound of the page size of {@link #list}. */
    private final int maxPageSize;

    private final Clock clock;

    @Autowired
    public ServiceRolloutHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 ServiceRolloutPlanner serviceRolloutPlanner,
                                 ServiceRolloutCredentials serviceRolloutCredentials,
                                 ServiceInstancesHandler serviceInstancesHandler,
                                 @Value("${service-management.rollouts.max-page-size:100}") int maxPageSize) {
        this(serviceRolloutJpaRepository, serviceRolloutPlanner, serviceRolloutCredentials, serviceInstancesHandler,
                maxPageSize, Clock.systemUTC());
    }

    ServiceRolloutHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                          ServiceRolloutPlanner serviceRolloutPlanner,
                          ServiceRolloutCredentials serviceRolloutCredentials,
                          ServiceInstancesHandler serviceInstancesHandler,
                          int maxPageSize,
                          Clock clock) {
        this.clock = clock;
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.serviceRolloutCredentials = serviceRolloutCredentials;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.maxPageSize = maxPageSize;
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
        return this.fullView(rollout, jwt);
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
        rollout.setCanResume(isCreator(rollout, jwt));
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
                throw conflict("Rollout in state " + rollout.getState() + " cannot be paused");
            }
            rollout.pause("Paused by user", Date.from(this.clock.instant()));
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
            r.setPausedAt(null);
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
            var now = Date.from(this.clock.instant());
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
