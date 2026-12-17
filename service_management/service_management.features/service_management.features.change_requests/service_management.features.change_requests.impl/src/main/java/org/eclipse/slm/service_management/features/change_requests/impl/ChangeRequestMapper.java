package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ModelInfo;
import org.eclipse.slm.service_management.features.change_requests.api.RequestedVia;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;
import org.eclipse.slm.service_management.features.change_requests.api.Trigger;

import java.util.ArrayList;
import java.util.List;

final class ChangeRequestMapper {

    private ChangeRequestMapper() {
    }

    static final String MASK = "******";

    /** For responses and other features: values of secret options are masked. */
    static ChangeRequest toDto(ChangeRequestEntity e) {
        return toDto(e, true);
    }

    /** Only for the execution and the content hash: with the real values of secret options. */
    static ChangeRequest toInternalDto(ChangeRequestEntity e) {
        return toDto(e, false);
    }

    private static List<ServiceOptionValueInput> optionValues(ChangeRequestEntity e, boolean mask) {
        if (!mask || e.secretOptionIds == null || e.secretOptionIds.isEmpty()) {
            return List.copyOf(e.serviceOptionValues);
        }
        return e.serviceOptionValues.stream()
                .map(v -> e.secretOptionIds.contains(v.serviceOptionId())
                        ? new ServiceOptionValueInput(v.serviceOptionId(), MASK) : v)
                .toList();
    }

    private static ChangeRequest toDto(ChangeRequestEntity e, boolean mask) {
        return new ChangeRequest(e.id, e.title, e.description, e.type, e.action, e.state, e.targetResourceId,
                e.targetServiceInstanceId, e.targetRef, uuids(e.affectedResourceIds),
                uuids(e.affectedServiceInstanceIds), e.deploymentCapabilityServiceId, e.serviceOfferingId, e.fromVersionId,
                e.toVersionId, optionValues(e, mask), e.riskClass, e.requiredApprovals,
                new Requester(e.requesterSubject, e.requesterName, e.requesterType),
                e.requestedViaChannel == null && e.requestedViaClientId == null && e.requestedViaAgentName == null ? null
                        : new RequestedVia(e.requestedViaChannel, e.requestedViaClientId, e.requestedViaAgentName),
                e.triggerType == null && e.triggerRef == null ? null : new Trigger(e.triggerType, e.triggerRef),
                e.modelName == null && e.modelVersion == null && e.modelHash == null ? null
                        : new ModelInfo(e.modelName, e.modelVersion, e.modelHash),
                e.diffRef, e.diffText, List.copyOf(e.changes), List.copyOf(e.evidence), List.copyOf(e.approvals),
                List.copyOf(e.escalationReasons), new ArrayList<>(e.jobIds), e.executionDetail, e.contentHash,
                e.approvalExpiresAt, e.executedOnBehalfOf, e.reviewStatus,
                e.reviewDueAt, e.archived, e.createdAt, e.submittedAt, e.decidedAt, e.finishedAt, List.copyOf(e.log));
    }

    static List<java.util.UUID> uuids(List<String> ids) {
        return ids == null ? List.of() : ids.stream().map(java.util.UUID::fromString).toList();
    }

    static List<String> strings(java.util.Collection<java.util.UUID> ids) {
        return ids == null ? new ArrayList<>() : new ArrayList<>(ids.stream().map(java.util.UUID::toString).toList());
    }
}
