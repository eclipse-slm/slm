package org.eclipse.slm.service_management.features.change_requests.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A proposed change of a target (resource or service instance) with everything needed to decide on it: action and
 * versions, justification, diff, structured changes, evidence, risk class; and its course: approvals, jobs, log.
 *
 * <p>{@code targetResourceId} is the resource (or cluster) the operation runs on; for UPDATE, ROLLBACK and UNDEPLOY it
 * is taken from the service instance. {@code requiredApprovals} comes from the risk class when the request is
 * submitted. {@code targetRef} names a target that is not a single instance, e.g. a rollout (action ROLLOUT);
 * {@code affectedResourceIds} / {@code affectedServiceInstanceIds} are all targets (access checks, notifications).
 * {@code contentHash} binds the approval to the content (version content, option values, target set): it is fixed on
 * submit and checked again before execution. {@code approvalExpiresAt}: an approval that is not executed by then
 * expires. {@code executedOnBehalfOf}: subject of the person whose rights were checked for the execution (the last
 * approver, or the requester for automatic approvals); the execution itself runs as the SLM (role slm-system).
 */
public record ChangeRequest(
        UUID id,
        String title,
        String description,
        ChangeRequestType type,
        ChangeRequestAction action,
        ChangeRequestState state,
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        String targetRef,
        List<UUID> affectedResourceIds,
        List<UUID> affectedServiceInstanceIds,
        UUID deploymentCapabilityServiceId,
        UUID serviceOfferingId,
        UUID fromVersionId,
        UUID toVersionId,
        List<ServiceOptionValueInput> serviceOptionValues,
        int riskClass,
        int requiredApprovals,
        Requester requester,
        RequestedVia requestedVia,
        Trigger trigger,
        ModelInfo model,
        String diffRef,
        String diffText,
        List<Change> changes,
        List<Evidence> evidence,
        List<Approval> approvals,
        List<String> escalationReasons,
        List<String> jobIds,
        String executionDetail,
        String contentHash,
        Instant approvalExpiresAt,
        String executedOnBehalfOf,
        ReviewStatus reviewStatus,
        Instant reviewDueAt,
        boolean archived,
        Instant createdAt,
        Instant submittedAt,
        Instant decidedAt,
        Instant finishedAt,
        List<ChangeRequestLogEntry> log
) {

    /** Whether all evidence passed (true without evidence). */
    public boolean allEvidencePassed() {
        return evidence != null && !evidence.isEmpty()
                && evidence.stream().allMatch(e -> e.status() == EvidenceStatus.PASSED);
    }
}
