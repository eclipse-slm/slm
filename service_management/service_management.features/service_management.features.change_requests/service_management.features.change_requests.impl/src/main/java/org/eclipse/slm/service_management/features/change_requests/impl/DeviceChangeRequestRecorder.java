package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestLogEntry;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * a pending review. The approval refers to {@link #APPROVER_REF} and not to the autonomy policy on purpose: an overdue
 * review of a policy approval lowers the autonomy level of the policy for all its targets, which the report of a single
 * device must not be able to cause. The device lowers its own level when a review is overdue.
 */
@Component
class DeviceChangeRequestRecorder implements DeviceChangeRequests {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceChangeRequestRecorder.class);

    static final String APPROVER_REF = "rule:device-autonomy";

    static final String TRIGGER_TYPE = "DEVICE_AUDIT_EVENT";

    private static final int MAX_TITLE_LENGTH = 255;

    private final ChangeRequestJpaRepository repository;

    private final ChangeControlService changeControlService;

    private final ApplicationEventPublisher eventPublisher;

    DeviceChangeRequestRecorder(ChangeRequestJpaRepository repository, ChangeControlService changeControlService,
                                ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.changeControlService = changeControlService;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public void recordApplied(AppliedDeviceChange change) {
        if (this.repository.existsById(change.changeRequestId())) {
            return;
        }
        var now = Instant.now();
        var entity = new ChangeRequestEntity(change.changeRequestId());
        entity.title = change.title().length() > MAX_TITLE_LENGTH ? change.title().substring(0, MAX_TITLE_LENGTH)
                : change.title();
        entity.description = change.description();
        entity.type = ChangeRequestType.STANDARD;
        entity.action = ChangeRequestAction.LOCAL_CHANGE;
        entity.state = ChangeRequestState.SUCCEEDED;
        entity.targetResourceId = change.resourceId();
        entity.targetServiceInstanceId = change.serviceInstanceId();
        entity.affectedResourceIds = ChangeRequestMapper.strings(List.of(change.resourceId()));
        entity.affectedServiceInstanceIds = ChangeRequestMapper.strings(List.of(change.serviceInstanceId()));
        entity.serviceOfferingId = change.serviceOfferingId();
        entity.riskClass = this.changeControlService.getSettings().defaultRiskClass();
        entity.requesterSubject = change.deviceSubject();
        entity.requesterName = change.deviceClientId();
        entity.requesterType = RequesterType.AGENT;
        entity.requestedViaClientId = change.deviceClientId();
        entity.requestedViaAgentName = change.reportedAgent();
        entity.triggerType = TRIGGER_TYPE;
        entity.triggerRef = change.changeRequestId().toString();
        entity.changes = new ArrayList<>(change.changes());
        entity.resourceOwnerGroups = new ArrayList<>(change.ownerGroups());
        entity.approvals.add(new Approval(ApproverType.POLICY, APPROVER_REF, APPROVER_REF, ApprovalDecision.APPROVED,
                null, change.appliedAt()));
        entity.requiredApprovals = 0;
        entity.reviewStatus = ReviewStatus.PENDING;
        entity.reviewDueAt = change.reviewDueAt();
        entity.createdAt = now;
        entity.submittedAt = now;
        entity.decidedAt = change.appliedAt();
        entity.finishedAt = change.appliedAt();
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.CREATED, change.deviceClientId(),
                "Applied by the device on its own at " + change.appliedAt()));
        entity.log.add(new ChangeRequestLogEntry(now, ChangeRequestEventType.AUTO_APPROVED, APPROVER_REF, null));
        try {
            this.repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            if (this.repository.existsById(change.changeRequestId())) {
                return; // recorded concurrently
            }
            throw e;
        }
        this.publish(entity);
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
    private void publish(ChangeRequestEntity entity) {
        try {
            this.eventPublisher.publishEvent(new ChangeRequestEvent(entity.id, ChangeRequestEventType.AUTO_APPROVED,
                    entity.state, entity.title, entity.riskClass, entity.requesterType, entity.targetResourceId,
                    entity.targetServiceInstanceId, Instant.now()));
        } catch (RuntimeException e) {
            LOG.error("Listener of change request [id='{}'] failed ({})", entity.id, e.getClass().getSimpleName());
        }
    }
}
