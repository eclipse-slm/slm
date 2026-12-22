package org.eclipse.slm.service_management.features.change_requests.api;

import java.util.List;
import java.util.UUID;

/**
 * Body of {@code POST /change-requests}. DEPLOY needs {@code targetResourceId}, {@code deploymentCapabilityServiceId},
 * {@code serviceOfferingId}, {@code toVersionId} (and the option values of the order); UPDATE needs
 * {@code targetServiceInstanceId} and {@code toVersionId}; UNDEPLOY needs {@code targetServiceInstanceId}.
 * ROLLOUT needs {@code targetRef} (e.g. the id of a rollout in state PENDING_APPROVAL).
 * RESOURCE_JOB and FIRMWARE_UPDATE need the {@code targetRef} of the planned change of the resource management
 * ({@code <type>:<id>}). {@code submit} (default true) submits the request right away; otherwise it stays a draft.
 * {@code diffText} is ignored: the service management builds the diff itself (current against target version);
 * {@code diffRef} (e.g. a link to a merge request) is kept as declared by the requester.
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
        @io.swagger.v3.oas.annotations.media.Schema(deprecated = true,
                description = "Ignored: the diff of a change request is built by the service management")
        String diffText,
        List<Change> changes,
        List<Evidence> evidence,
        Boolean submit
) {
}
