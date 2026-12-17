package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Action handler for change requests with action {@code ROLLOUT}: one change request covers a whole rollout, its
 * {@code targetRef} is the id of the rollout (state {@code PENDING_APPROVAL}).
 * <ul>
 *     <li>{@link #resolve}: only the creator of the rollout can propose it; all pending targets are the affected
 *     instances and resources (access checks and change control of the change request). The limits for agents are
 *     checked again.</li>
 *     <li>{@link #contentHash}: offering, mode, target version and its content, the planned targets (instance, from
 *     and to version, with the content of each version to change to), {@code maxParallel}, {@code maxFailures} and
 *     the reason. The rollout does not change while it waits for approval, so the approval is bound to exactly this
 *     plan.</li>
 *     <li>{@link #execute}: starts the rollout ({@code PENDING}); its targets run later as the SLM itself and the
 *     executor completes the change request when the rollout ends ({@code completesLater}).</li>
 *     <li>A rollout back to a version or to the previous versions names its {@link #rollbackTargets} (every planned
 *     target with the version it goes back to): the change management applies the rule of single-instance rollbacks
 *     to each, no approval only if every target meets it.</li>
 *     <li>A rejected or withdrawn change request cancels the waiting rollout, one that failed before the start fails
 *     it.</li>
 * </ul>
 */
@Component
public class ServiceRolloutChangeRequestActionHandler implements ChangeRequestActionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutChangeRequestActionHandler.class);

    private static final int MAX_ATTEMPTS = 3;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ObjectProvider<ChangeRequestQueries> changeRequestQueries;

    private final ServiceRolloutGates gates;

    private final Clock clock;

    @Autowired
    public ServiceRolloutChangeRequestActionHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                                    ServiceRolloutPlanner serviceRolloutPlanner,
                                                    ObjectProvider<ChangeRequestQueries> changeRequestQueries,
                                                    ServiceRolloutGates gates) {
        this(serviceRolloutJpaRepository, serviceRolloutPlanner, changeRequestQueries, gates, Clock.systemUTC());
    }

    ServiceRolloutChangeRequestActionHandler(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                             ServiceRolloutPlanner serviceRolloutPlanner,
                                             ObjectProvider<ChangeRequestQueries> changeRequestQueries,
                                             ServiceRolloutGates gates,
                                             Clock clock) {
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.changeRequestQueries = changeRequestQueries;
        this.gates = gates;
        this.clock = clock;
    }

    @Override
    public boolean supports(ChangeRequestAction action) {
        return action == ChangeRequestAction.ROLLOUT;
    }

    @Override
    public ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester) {
        var rollout = this.rolloutOf(request.targetRef());
        if (rollout.getState() != ServiceRolloutState.PENDING_APPROVAL || rollout.getChangeRequestId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Rollout [" + rollout.getId() + "] is "
                    + rollout.getState() + (rollout.getChangeRequestId() == null ? ""
                    : " and has change request [" + rollout.getChangeRequestId() + "]")
                    + ", only a new rollout waiting for approval can be proposed");
        }
        // the rights of the creator were checked when the rollout was planned with their token
        if (!(requester instanceof JwtAuthenticationToken jwt)
                || !Objects.equals(rollout.getCreatedBy(), KeycloakTokenUtil.getUserUuid(jwt))) {
            throw new AccessDeniedException("Only the creator of rollout [" + rollout.getId() + "] can propose it");
        }
        var targets = pendingTargets(rollout);
        if (targets.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rollout [" + rollout.getId()
                    + "] has no service instance to change");
        }
        this.serviceRolloutPlanner.requireAgentLimits(rollout.getMode(), targets.size(),
                this.serviceRolloutPlanner.isAgent(requester));
        var resources = targets.stream().map(ServiceRolloutTarget::getResourceId).filter(Objects::nonNull)
                .distinct().toList();
        var instances = targets.stream().map(ServiceRolloutTarget::getServiceInstanceId).toList();
        var toVersion = rollout.getMode() == ServiceRolloutMode.ROLLBACK_TO_PREVIOUS ? null
                : rollout.getTargetServiceOfferingVersionId();
        return new ResolvedTarget(null, null, rollout.getId().toString(), resources, instances,
                rollout.getServiceOfferingId(), null, null, toVersion);
    }

    @Override
    public String contentHash(ChangeRequest changeRequest) {
        var rollout = this.serviceRolloutJpaRepository.findById(parse(changeRequest.targetRef())).orElse(null);
        if (rollout == null) {
            return null;
        }
        ServiceOffering offering;
        try {
            offering = this.serviceRolloutPlanner.getOffering(rollout.getServiceOfferingId());
        } catch (ResponseStatusException e) {
            return null;
        }
        var content = new StringBuilder()
                .append("action=").append(ChangeRequestAction.ROLLOUT)
                .append("\nrollout=").append(rollout.getId())
                .append("\noffering=").append(rollout.getServiceOfferingId())
                .append("\nmode=").append(rollout.getMode())
                .append("\ntargetVersion=").append(rollout.getTargetServiceOfferingVersionId())
                .append("\nmaxParallel=").append(rollout.getMaxParallel())
                .append("\nmaxFailures=").append(rollout.getMaxFailures())
                .append("\nreason=").append(rollout.getReason());
        if (rollout.getTargetServiceOfferingVersionId() != null) {
            var versionContent = versionContent(offering, rollout.getTargetServiceOfferingVersionId());
            if (versionContent.isEmpty()) {
                return null;   // the content of the version cannot be fixed: the rollout cannot be executed
            }
            content.append("\ntargetVersionContent=").append(versionContent.get());
        }
        var targets = pendingTargets(rollout).stream()
                .sorted(Comparator.comparing(t -> t.getServiceInstanceId().toString()))
                .toList();
        for (var target : targets) {
            content.append("\ntarget=").append(target.getServiceInstanceId())
                    .append(':').append(target.getFromServiceOfferingVersionId())
                    .append("->").append(target.getToServiceOfferingVersionId());
            if (target.getToServiceOfferingVersionId() != null) {
                content.append('@').append(versionContent(offering, target.getToServiceOfferingVersionId())
                        .orElse("unknown"));
            }
        }
        return sha256(content.toString());
    }

    @Override
    public ExecutionResult execute(ChangeRequest changeRequest, Authentication executor) {
        var rolloutId = parse(changeRequest.targetRef());
        for (var attempt = 1; ; attempt++) {
            var rollout = this.serviceRolloutJpaRepository.findById(rolloutId).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.CONFLICT, "Rollout [" + rolloutId + "] does not exist"));
            if (rollout.getState() != ServiceRolloutState.PENDING_APPROVAL) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Rollout [" + rolloutId + "] is "
                        + rollout.getState() + ", only a rollout waiting for approval can be started");
            }
            rollout.setChangeRequestId(changeRequest.id());
            rollout.setState(ServiceRolloutState.PENDING);
            rollout.setStateMessage(null);
            try {
                this.serviceRolloutJpaRepository.save(rollout);
                LOG.info("Rollout [id='{}'] approved by change request [id='{}'], starting", rolloutId,
                        changeRequest.id());
                return new ExecutionResult(null, null, true);
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    /**
     * A rollout back to a version or to the previous versions: every planned target with the version it goes back to
     * (for {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS} the directly previous version of each instance, resolved
     * when the rollout was planned), so the change management applies the rule of single-instance rollbacks to each.
     * Empty for updates.
     */
    @Override
    public List<RollbackTarget> rollbackTargets(ChangeRequest changeRequest) {
        var rollout = this.serviceRolloutJpaRepository.findById(parse(changeRequest.targetRef())).orElse(null);
        if (rollout == null || rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION) {
            return List.of();
        }
        var targets = pendingTargets(rollout);
        if (targets.isEmpty() || targets.stream().anyMatch(t -> t.getToServiceOfferingVersionId() == null)) {
            return List.of();
        }
        return targets.stream().map(t -> new RollbackTarget(t.getServiceInstanceId(), rollout.getServiceOfferingId(),
                t.getToServiceOfferingVersionId())).toList();
    }

    /**
     * What the rollout does to each planned target: an update to version (UPDATE) or a rollback (ROLLBACK, also
     * {@link ServiceRolloutMode#ROLLBACK_TO_VERSION}), with the version each target changes from and to. Empty if the
     * rollout is unknown.
     */
    @Override
    public Optional<PerTargetChanges> perTargetChanges(ChangeRequest changeRequest) {
        UUID rolloutId;
        try {
            rolloutId = parse(changeRequest.targetRef());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        var rollout = this.serviceRolloutJpaRepository.findById(rolloutId).orElse(null);
        if (rollout == null) {
            return Optional.empty();
        }
        var action = rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION ? ChangeRequestAction.UPDATE
                : ChangeRequestAction.ROLLBACK;
        return Optional.of(new PerTargetChanges(action, pendingTargets(rollout).stream()
                .map(t -> new TargetChange(t.getServiceInstanceId(), t.getResourceId(), rollout.getServiceOfferingId(),
                        t.getFromServiceOfferingVersionId(), t.getToServiceOfferingVersionId()))
                .toList()));
    }

    /**
     * A rollout follows its change request when that ends without the rollout:
     * <ul>
     *     <li>waiting for approval: rejected or withdrawn cancels it, failed before the start (e.g. approval expired,
     *     content changed) fails it;</li>
     *     <li>started (pending, running or paused): a change request that fails while it executes (e.g. its approval
     *     expired or was revoked, autonomy switched off, see
     *     {@link org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions#executionOf})
     *     cancels it with the reason, as a cancel by a user does: waiting targets are not started, running ones are
     *     tracked until they end.</li>
     * </ul>
     */
    @EventListener
    public void onChangeRequestEvent(ChangeRequestEvent event) {
        if (event.type() != ChangeRequestEventType.REJECTED && event.type() != ChangeRequestEventType.WITHDRAWN
                && event.type() != ChangeRequestEventType.FAILED) {
            return;
        }
        var queries = this.changeRequestQueries.getIfAvailable();
        var changeRequest = queries == null ? Optional.<ChangeRequest>empty() : queries.findById(event.changeRequestId());
        if (changeRequest.isEmpty() || changeRequest.get().action() != ChangeRequestAction.ROLLOUT) {
            return;
        }
        UUID rolloutId;
        try {
            rolloutId = UUID.fromString(changeRequest.get().targetRef());
        } catch (RuntimeException e) {
            return;
        }
        for (var attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            var rollout = this.serviceRolloutJpaRepository.findById(rolloutId).orElse(null);
            if (rollout == null) {
                return;
            }
            var failed = event.type() == ChangeRequestEventType.FAILED;
            var detail = changeRequest.get().executionDetail();
            var message = "Change request " + event.changeRequestId() + " " + event.type().name().toLowerCase()
                    + (failed && detail != null ? ": " + detail : "");
            if (rollout.getState() == ServiceRolloutState.PENDING_APPROVAL) {
                this.end(rollout, failed ? ServiceRolloutState.FAILED : ServiceRolloutState.CANCELLED, message,
                        ServiceRolloutExecutor.MESSAGE_NOT_APPROVED);
            } else if (failed && rollout.getState().isActive()
                    && event.changeRequestId().equals(rollout.getChangeRequestId())) {
                this.end(rollout, ServiceRolloutState.CANCELLED, message,
                        ServiceRolloutExecutor.MESSAGE_CHANGE_REQUEST_ENDED);
            } else {
                return;
            }
            if (rollout.getChangeRequestId() == null) {
                rollout.setChangeRequestId(event.changeRequestId());
            }
            try {
                this.serviceRolloutJpaRepository.save(rollout);
                LOG.info("Rollout [id='{}'] {}: {}", rolloutId, rollout.getState(), rollout.getStateMessage());
                return;
            } catch (OptimisticLockingFailureException e) {
                LOG.debug("Rollout [id='{}'] changed concurrently, retrying", rolloutId);
            }
        }
    }

    /** Ends the rollout: pending targets are skipped, running ones are tracked by the executor until they end. */
    private void end(ServiceRollout rollout, ServiceRolloutState state, String message, String targetMessage) {
        var now = Date.from(this.clock.instant());
        rollout.setState(state);
        rollout.setStateMessage(ServiceRolloutExecutor.truncate(message));
        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.PENDING) {
                target.setState(ServiceRolloutTargetState.SKIPPED);
                target.setMessage(targetMessage);
                target.setFinishedAt(now);
            }
        }
        // jobs that wait for the production window are cancelled; running ones are tracked until they end
        this.gates.cancelWaitingTargets(rollout, targetMessage, now);
        if (rollout.countStartedTargets() == 0) {
            rollout.setFinished(now);
        }
    }

    private ServiceRollout rolloutOf(String targetRef) {
        var id = parse(targetRef);
        return this.serviceRolloutJpaRepository.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Rollout [" + id + "] not found"));
    }

    /** The targets the rollout will change (planned as pending, i.e. not skipped). */
    private static List<ServiceRolloutTarget> pendingTargets(ServiceRollout rollout) {
        return rollout.getTargets().stream()
                .filter(t -> t.getState() == ServiceRolloutTargetState.PENDING)
                .toList();
    }

    private static Optional<String> versionContent(ServiceOffering offering, UUID versionId) {
        return offering.hasVersionWithId(versionId).map(ServiceOfferingVersion::getContentHash);
    }

    private static UUID parse(String targetRef) {
        if (targetRef == null || targetRef.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ROLLOUT needs targetRef (id of the rollout)");
        }
        try {
            return UUID.fromString(targetRef.trim());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetRef is not a rollout id");
        }
    }

    private static String sha256(String content) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
