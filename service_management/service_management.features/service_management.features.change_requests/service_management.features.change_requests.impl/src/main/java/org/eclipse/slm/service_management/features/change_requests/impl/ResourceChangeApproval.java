package org.eclipse.slm.service_management.features.change_requests.impl;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * Whether the resource management may start jobs of the plan {@code targetRef} with a change request.
 *
 * @param targetRef   null unless executing
 * @param contentHash hash of the approved plan, null unless executing
 * @param emergency   production windows do not apply
 */
@Schema(requiredProperties = {"changeRequestId", "executing", "emergency"})
public record ResourceChangeApproval(UUID changeRequestId, String targetRef, String contentHash, boolean executing,
                                     boolean emergency) {
}
