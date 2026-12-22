package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestLogEntry;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Records changes a device applied on its own as change requests (action {@link ChangeRequestAction#LOCAL_CHANGE}) with
 * a pending review, and changes it asks for as submitted ones a person decides on. The approval refers to {@link #APPROVER_REF} and not to the autonomy policy on purpose: an overdue
 * review of a policy approval lowers the autonomy level of the policy for all its targets, which the report of a single
 * device must not be able to cause. The device lowers its own level when a review is overdue.
 */
@Component
class DeviceChangeRequestRecorder implements DeviceChangeRequests {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceChangeRequestRecorder.class);

    static final String APPROVER_REF = "rule:device-autonomy";

    static final String TRIGGER_TYPE = "DEVICE_AUDIT_EVENT";

    private static final int MAX_TITLE_LENGTH = 255;

    /** Leaves room for the reference to the event in the column of 2048 characters. */
    private static final int MAX_DETAIL_LENGTH = 1900;

    /** Undecided or unfinished change requests a device may have per service instance: it cannot flood the approvers. */
    static final int MAX_OPEN_PER_INSTANCE = 20;

    private static final List<ChangeRequestState> OPEN = List.of(ChangeRequestState.SUBMITTED,
            ChangeRequestState.APPROVED, ChangeRequestState.EXECUTING);

    private final ChangeRequestJpaRepository repository;

    private final ChangeControlService changeControlService;

    private final RiskClassService riskClassService;

    private final LocalChangeActionHandler localChangeActionHandler;

    private final ObjectProvider<ChangeRequestCompletion> completion;

    private final ApplicationEventPublisher eventPublisher;

    DeviceChangeRequestRecorder(ChangeRequestJpaRepository repository, ChangeControlService changeControlService,
                                RiskClassService riskClassService, LocalChangeActionHandler localChangeActionHandler,
                                ObjectProvider<ChangeRequestCompletion> completion,
                                ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.changeControlService = changeControlService;
        this.riskClassService = riskClassService;
        this.localChangeActionHandler = localChangeActionHandler;
        this.completion = completion;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public void recordApplied(DeviceChange change) {
        if (this.repository.existsById(change.changeRequestId())) {
            return;
        }
        var now = Instant.now();
        var entity = this.newEntity(change, now, this.changeControlService.getSettings().defaultRiskClass());
        entity.state = ChangeRequestState.SUCCEEDED;
        entity.approvals.add(new Approval(ApproverType.POLICY, APPROVER_REF, APPROVER_REF, ApprovalDecision.APPROVED,
                null, change.occurredAt()));
        entity.requiredApprovals = 0;
        entity.reviewStatus = ReviewStatus.PENDING;
        entity.reviewDueAt = change.reviewDueAt();
        entity.decidedAt = change.occurredAt();
        entity.finishedAt = change.occurredAt();
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.CREATED, change.deviceClientId(),
                "Applied by the device on its own at " + change.occurredAt()));
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.AUTO_APPROVED, APPROVER_REF, null));
        this.save(entity, ChangeRequestEventType.AUTO_APPROVED);
    }

    @Override
    public void propose(DeviceChange change) {
        if (this.repository.existsById(change.changeRequestId())) {
            return;
        }
        var defaultRiskClass = this.changeControlService.getSettings().defaultRiskClass();
        // the device may give a higher class, never a lower one; an unknown class counts as the default
        var riskClass = this.riskClassService.find(change.riskClass() == null ? defaultRiskClass
                : Math.max(change.riskClass(), defaultRiskClass)).orElseGet(() -> this.riskClassService.get(defaultRiskClass));
        if (!riskClass.agentsMayPropose()) {
            LOG.warn("Change proposed by device [{}] not recorded: agents may not propose changes of risk class {}",
                    change.deviceClientId(), riskClass.level());
            return;
        }
        var open = OPEN.stream().flatMap(state -> this.repository
                .findByStateAndTargetServiceInstanceId(state, change.serviceInstanceId()).stream())
                .filter(e -> e.action == ChangeRequestAction.LOCAL_CHANGE).toList();
        if (open.size() >= MAX_OPEN_PER_INSTANCE || open.stream().anyMatch(e -> sameChanges(e.changes, change.changes()))) {
            LOG.info("Change proposed by device [{}] not recorded: {} change requests are open or the same one is",
                    change.deviceClientId(), open.size());
            return;
        }
        var now = Instant.now();
        var entity = this.newEntity(change, now, riskClass.level());
        entity.state = ChangeRequestState.SUBMITTED;
        entity.requiredApprovals = Math.max(1, riskClass.requiredApprovals());
        entity.escalationReasons = new ArrayList<>(change.reasons());
        entity.contentHash = this.localChangeActionHandler.contentHash(ChangeRequestMapper.toInternalDto(entity));
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.CREATED, change.deviceClientId(),
                "Asked for by the device at " + change.occurredAt()));
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.SUBMITTED, change.deviceClientId(), null));
        if (!change.reasons().isEmpty()) {
            entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.ESCALATED, change.deviceClientId(),
                    String.join("; ", change.reasons())));
        }
        this.save(entity, ChangeRequestEventType.SUBMITTED);
    }

    @Override
    public boolean complete(UUID changeRequestId, UUID serviceInstanceId, UUID eventId, List<Change> changes,
                            boolean succeeded, String detail) {
        var entity = this.repository.findById(changeRequestId).orElse(null);
        if (entity == null || entity.action != ChangeRequestAction.LOCAL_CHANGE
                || !serviceInstanceId.equals(entity.targetServiceInstanceId)
                || (succeeded && !sameChanges(entity.changes, changes))) {
            return false;
        }
        var reference = "(event " + eventId + ")";
        if (entity.state != ChangeRequestState.EXECUTING) {
            // reported before by the same event; any other report has no approval any more
            return entity.executionDetail != null && entity.executionDetail.endsWith(reference);
        }
        var text = detail == null || detail.isBlank() ? "Reported by the device" : detail;
        this.completion.getObject().complete(changeRequestId, succeeded,
                (text.length() > MAX_DETAIL_LENGTH ? text.substring(0, MAX_DETAIL_LENGTH) : text) + " " + reference);
        return true;
    }

    private static boolean sameChanges(List<Change> first, List<Change> second) {
        return first != null && second != null && first.size() == second.size() && values(first).equals(values(second));
    }

    private static Map<String, String> values(List<Change> changes) {
        var values = new HashMap<String, String>();
        changes.forEach(change -> values.put(change.key(), change.newValue()));
        return values;
    }

    private ChangeRequestEntity newEntity(DeviceChange change, Instant now, int riskClass) {
        var entity = new ChangeRequestEntity(change.changeRequestId());
        entity.title = change.title().length() > MAX_TITLE_LENGTH ? change.title().substring(0, MAX_TITLE_LENGTH)
                : change.title();
        entity.description = change.description();
        entity.type = ChangeRequestType.STANDARD;
        entity.action = ChangeRequestAction.LOCAL_CHANGE;
        entity.targetResourceId = change.resourceId();
        entity.targetServiceInstanceId = change.serviceInstanceId();
        entity.affectedResourceIds = ChangeRequestMapper.strings(List.of(change.resourceId()));
        entity.affectedServiceInstanceIds = ChangeRequestMapper.strings(List.of(change.serviceInstanceId()));
        entity.serviceOfferingId = change.serviceOfferingId();
        entity.riskClass = riskClass;
        entity.requesterSubject = change.deviceSubject();
        entity.requesterName = change.deviceClientId();
        entity.requesterType = RequesterType.AGENT;
        entity.requestedViaClientId = change.deviceClientId();
        entity.requestedViaAgentName = change.reportedAgent();
        entity.triggerType = TRIGGER_TYPE;
        entity.triggerRef = change.changeRequestId().toString();
        entity.changes = new ArrayList<>(change.changes());
        entity.resourceOwnerGroups = new ArrayList<>(change.ownerGroups());
        entity.createdAt = now;
        entity.submittedAt = now;
        return entity;
    }

    private void save(ChangeRequestEntity entity, ChangeRequestEventType event) {
        try {
            this.repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            if (this.repository.existsById(entity.id)) {
                return; // recorded concurrently
            }
            throw e;
        }
        this.publish(entity, event);
    }

    @Override
    public Map<UUID, Status> findStatus(Collection<UUID> changeRequestIds) {
        var result = new HashMap<UUID, Status>();
        if (!changeRequestIds.isEmpty()) {
            for (var entity : this.repository.findAllById(changeRequestIds)) {
                if (entity.action == ChangeRequestAction.LOCAL_CHANGE) {
                    result.put(entity.id, new Status(entity.state, entity.reviewStatus, entity.reviewDueAt));
                }
            }
        }
        return result;
    }

    /** Tells the approvers and owners. */
    private void publish(ChangeRequestEntity entity, ChangeRequestEventType event) {
        try {
            this.eventPublisher.publishEvent(new ChangeRequestEvent(entity.id, event,
                    entity.state, entity.title, entity.riskClass, entity.requesterType, entity.targetResourceId,
                    entity.targetServiceInstanceId, Instant.now()));
        } catch (RuntimeException e) {
            LOG.error("Listener of change request [id='{}'] failed ({})", entity.id, e.getClass().getSimpleName());
        }
    }
}
