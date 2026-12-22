package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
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
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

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
    private final Clock clock;

    @Autowired
    public ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                           ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                           RequesterRights requesterRights) {
        this(productionWindows, repository, objectMapper, notifications, requesterRights, Clock.systemUTC());
    }

    ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                    ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                    RequesterRights requesterRights, Clock clock) {
        this.productionWindows = productionWindows;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.notifications = notifications;
        this.requesterRights = requesterRights;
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

    private void checkNoneWaits(Collection<UUID> resourceIds) {
        for (var state : List.of(GatedResourceJobState.WAITING, GatedResourceJobState.STARTING)) {
            for (var other : this.repository.findByState(state)) {
                if (!Collections.disjoint(other.getResourceIds(), resourceIds)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "A " + other.getKind()
                            + " waits for the production window of the same resource (gated job '" + other.getId()
                            + "'); cancel it first");
                }
            }
        }
    }

    /** Records the result of an evaluation; the windows count as open only if all are. */
    static void evaluated(GatedResourceJob job, List<ProductionWindowState> states, Instant now) {
        var closed = states.stream().filter(state -> !state.open()).toList();
        job.setLastEvaluatedAt(Date.from(now));
        job.setPollIntervalSeconds(Collections.min(
                states.stream().map(ProductionWindowState::pollIntervalSeconds).toList()));
        job.setLastEvaluation(shorten(closed.isEmpty() ? "open" : closed.stream()
                .map(state -> state.resourceId() + ": " + state.detail()).collect(Collectors.joining("; "))));
        var starts = closed.stream().map(ProductionWindowState::nextWindowStart).toList();
        job.setNextWindowStart(starts.isEmpty() || starts.stream().anyMatch(Objects::isNull) ? null
                : Date.from(Collections.max(starts)));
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
