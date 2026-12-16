package org.eclipse.slm.service_management.features.change_requests.api;

import java.util.List;
import java.util.UUID;

/**
 * Body of {@code POST /change-requests}. DEPLOY needs {@code targetResourceId}, {@code deploymentCapabilityServiceId},
 * {@code serviceOfferingId}, {@code toVersionId} (and the option values of the order); UPDATE needs
 * {@code targetServiceInstanceId} and {@code toVersionId}; UNDEPLOY needs {@code targetServiceInstanceId}.
 * ROLLOUT needs {@code targetRef} (e.g. the id of a rollout in state PENDING_APPROVAL). {@code submit} (default true) submits the request right away; otherwise it stays a draft.
 */
public record ChangeRequestCreateRequest(
        String title,
        String description,
        ChangeRequestAction action,
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        String targetRef,
        UUID deploymentCapabilityServiceId,
        UUID serviceOfferingId,
        UUID toVersionId,
        List<ServiceOptionValueInput> serviceOptionValues,
        Integer riskClass,
        RequestedVia requestedVia,
        Trigger trigger,
        ModelInfo model,
        String diffRef,
        String diffText,
        List<Change> changes,
        List<Evidence> evidence,
        Boolean submit
) {
}
