package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.jobguard.ChangeControlClient;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.resource_management.common.jobguard.ResourceUnderChangeControlException;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.features.production_windows.ProductionWindows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Entry of the production windows for jobs of the resource management. The REST controllers ask {@link #gate} after
 * access, roles and change control were checked: if a resource the job changes has a closed window, the job is stored
 * and {@link GatedResourceJobRunner} starts it when all windows are open at the same time.
 */
@Component
public class ResourceJobGate {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceJobGate.class);

    private final ProductionWindows productionWindows;
    private final GatedResourceJobJpaRepository repository;
    private final ObjectMapper objectMapper;
    private final GatedResourceJobNotifications notifications;
    private final RequesterRights requesterRights;
    private final ChangeControlClient changeControlClient;
    private final Clock clock;

    @Autowired
    public ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                           ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                           RequesterRights requesterRights, ChangeControlClient changeControlClient) {
        this(productionWindows, repository, objectMapper, notifications, requesterRights, changeControlClient,
                Clock.systemUTC());
    }

    ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                    ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                    RequesterRights requesterRights, ChangeControlClient changeControlClient, Clock clock) {
        this.productionWindows = productionWindows;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.notifications = notifications;
        this.requesterRights = requesterRights;
        this.changeControlClient = changeControlClient;
        this.clock = clock;
    }

    /**
     * @param payload what the {@link GatedResourceJobHandler} needs to start the job later, stored as JSON
     * @return the waiting job, or empty if the caller shall start the job now
     * @throws ResponseStatusException 409 if a job already waits for one of the resources
     */
    public Optional<GatedResourceJob> gate(ResourceOperation operation, Object payload, JwtAuthenticationToken jwt) {
        this.checkNoneWaits(operation.resourceIds());
        var states = operation.resourceIds().stream().map(this.productionWindows::stateOf)
                .filter(ProductionWindowState::hasWindow).toList();
        if (states.stream().allMatch(ProductionWindowState::open)) {
            return Optional.empty();
        }
        var user = UserContext.fromJwt(jwt);
        var now = this.clock.instant();
        var job = new GatedResourceJob();
        job.setKind(operation.kind());
        job.setResourceIds(operation.resourceIds());
        var windows = new HashMap<UUID, UUID>();
        states.forEach(state -> windows.put(state.resourceId(), state.profileId()));
        job.setWindows(windows);
        job.setPayload(this.objectMapper.writeValueAsString(payload));
        job.setRequestedBy(user.getUserId());
        job.setAccessChecked(this.requesterRights.accessible(operation.resourceIds(), user, AccessMode.WRITE));
        job.setCreated(Date.from(now));
        job.setDeadline(Date.from(now.plus(Duration.ofMinutes(Collections.min(
                states.stream().map(ProductionWindowState::timeoutMinutes).toList())))));
        evaluated(job, states, now);
        var saved = this.repository.save(job);
        LOG.info("{} on {} waits for the production window as gated job [id='{}']: {}", operation.kind(),
                operation.resourceIds(), saved.getId(), saved.getLastEvaluation());
        return Optional.of(saved);
    }

    /**
     * Whether a job without a request may start now, e.g. of a scheduler that works off the plan of a user. The token of
     * the user no longer exists, so everything a request checks before {@link #gate(ResourceOperation, Object,
     * JwtAuthenticationToken)} is checked here with the current rights of the user: role, write access to every
     * resource and change control; then the production windows. Nothing is stored: a caller that may not start yet
     * keeps the job itself and asks again, right before every start.
     *
     * @param requesterId Keycloak user id of the user the job runs for
     * @throws RequesterRights.RequesterRightsLostException if the user was deleted or misses the role or an access
     * @throws ResourceUnderChangeControlException          if a resource is under change control and the user is not an
     *                                                      administrator
     * @throws JobCheckUnavailableException                 if a check could not be made: do not start, ask again later
     */
    public JobStartDecision decide(ResourceOperation operation, String requesterId) {
        if (operation.resourceIds().isEmpty()) {
            throw new IllegalArgumentException("A job without resources cannot be checked");
        }
        var user = available("rights of the requester",
                () -> this.requesterRights.check(requesterId, operation.resourceIds()));
        var underChangeControl = new ArrayList<UUID>();
        for (var resourceId : operation.resourceIds()) {
            if (!available("change control", () -> this.changeControlClient.isUnderChangeControl(resourceId))) {
                continue;
            }
            if (!user.isAdmin()) {
                throw new ResourceUnderChangeControlException("Resource [" + resourceId + "] is under change control: "
                        + operation.kind() + " is only allowed for admins");
            }
            underChangeControl.add(resourceId);
        }
        var waiting = this.waitingFor(operation.resourceIds());
        if (waiting.isPresent()) {
            return new JobStartDecision.OtherJobWaits(waiting.get().getId(), waiting.get().getKind());
        }
        var closed = available("production window", () -> operation.resourceIds().stream()
                .map(this.productionWindows::stateOf).toList()).stream()
                .filter(state -> state.hasWindow() && !state.open()).toList();
        if (!closed.isEmpty()) {
            return new JobStartDecision.WindowClosed(detailOf(closed), nextStartOf(closed), pollIntervalOf(closed));
        }
        if (!underChangeControl.isEmpty()) {
            LOG.warn("{} for admin [id='{}'] on resources {} under change control (no change request for jobs of the "
                    + "resource management)", operation.kind(), requesterId, underChangeControl);
        }
        return new JobStartDecision.StartNow();
    }

    private static <T> T available(String check, Supplier<T> call) {
        try {
            return call.get();
        } catch (RequesterRights.RequesterRightsLostException e) {
            throw e;
        } catch (RuntimeException e) {
            // Class name only and no cause: messages of client exceptions may contain tokens
            throw new JobCheckUnavailableException("The " + check + " could not be checked ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    private void checkNoneWaits(Collection<UUID> resourceIds) {
        this.waitingFor(resourceIds).ifPresent(other -> {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A " + other.getKind()
                    + " waits for the production window of the same resource (gated job '" + other.getId()
                    + "'); cancel it first");
        });
    }

    private Optional<GatedResourceJob> waitingFor(Collection<UUID> resourceIds) {
        return Stream.of(GatedResourceJobState.WAITING, GatedResourceJobState.STARTING)
                .flatMap(state -> this.repository.findByState(state).stream())
                .filter(other -> !Collections.disjoint(other.getResourceIds(), resourceIds))
                .findFirst();
    }

    /** Records the result of an evaluation; the windows count as open only if all are. */
    static void evaluated(GatedResourceJob job, List<ProductionWindowState> states, Instant now) {
        var closed = states.stream().filter(state -> !state.open()).toList();
        job.setLastEvaluatedAt(Date.from(now));
        job.setPollIntervalSeconds(pollIntervalOf(states));
        job.setLastEvaluation(shorten(closed.isEmpty() ? "open" : detailOf(closed)));
        var next = nextStartOf(closed);
        job.setNextWindowStart(next == null ? null : Date.from(next));
    }

    private static String detailOf(List<ProductionWindowState> closed) {
        return closed.stream().map(state -> state.resourceId() + ": " + state.detail()).collect(Collectors.joining("; "));
    }

    /** When the closed windows open next, null if not known for all of them. */
    private static Instant nextStartOf(List<ProductionWindowState> closed) {
        var starts = closed.stream().map(ProductionWindowState::nextWindowStart).toList();
        return starts.isEmpty() || starts.stream().anyMatch(Objects::isNull) ? null : Collections.max(starts);
    }

    private static int pollIntervalOf(List<ProductionWindowState> states) {
        return Collections.min(states.stream().map(ProductionWindowState::pollIntervalSeconds).toList());
    }

    /** Reads the payload given to {@link #gate}, for the {@link GatedResourceJobHandler}. */
    public <T> T payloadOf(GatedResourceJob job, Class<T> type) {
        return this.objectMapper.readValue(job.getPayload(), type);
    }

    /** Cancels a waiting job; 409 if it does not wait (anymore). */
    public GatedResourceJob cancel(GatedResourceJob job, String cancelledBy) {
        if (job.getState() != GatedResourceJobState.WAITING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' is "
                    + job.getState() + ", only waiting jobs can be cancelled");
        }
        job.setCancelledBy(cancelledBy);
        try {
            return this.finish(job, GatedResourceJobState.CANCELLED, null);
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId()
                    + "' is starting or changed meanwhile, only waiting jobs can be cancelled");
        }
    }

    GatedResourceJob finish(GatedResourceJob job, GatedResourceJobState state, String failure) {
        job.setState(state);
        job.setFinishedAt(Date.from(this.clock.instant()));
        job.setFailure(shorten(failure));
        // the parameters may contain passwords and are not needed any more
        job.setPayload(null);
        LOG.info("Gated job [id='{}'] {} {}", job.getId(), state, failure == null ? "" : failure);
        var saved = this.repository.saveAndFlush(job);
        this.notifications.finished(saved);
        return saved;
    }

    private static String shorten(String text) {
        return text == null || text.length() <= 2000 ? text : text.substring(0, 1997) + "...";
    }
}
