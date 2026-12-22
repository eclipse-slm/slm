package org.eclipse.slm.resource_management.common.change_plans;

import io.swagger.v3.oas.annotations.media.Schema;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What a planned change of resources does, as shown to the approvers of its change request.
 *
 * @param type        type of the {@link ResourceChangePlanProvider}
 * @param id          id of the plan within its type
 * @param requesterId Keycloak subject of the user who planned the change and whose rights apply to it
 * @param items       every resource the plan changes; may never contain secrets of the job
 * @param scheduledAt when the plan starts at the earliest, null: as soon as it is approved
 * @param contentHash over everything that has an effect, also what is not shown (e.g. passwords); a different value
 *                    means that the plan is not the approved one
 */
public record ResourceChangePlan(String type, String id, String title, String requesterId, ResourceJobKind kind,
                                 List<Item> items, Instant scheduledAt, String contentHash) {

    /**
     * @param subject     what changes on the resource, e.g. the capability or the firmware
     * @param fromVersion null if unknown or without versions
     * @param toVersion   null if unknown or without versions
     */
    @Schema(name = "ResourceChangePlanItem")
    public record Item(UUID resourceId, String subject, String fromVersion, String toVersion) {
    }

    /** Target of the change request for a plan. */
    public static String targetRefOf(String type, String id) {
        return type + ":" + id;
    }
}
