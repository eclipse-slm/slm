package org.eclipse.slm.ansible_service.api.model;

import java.util.List;
import java.util.UUID;

/**
 * A resource a job targets.
 *
 * @param resourceId resource whose host(s) are part of the inventory
 * @param groups     optional extra inventory groups for the host(s) of this resource, chosen by the caller (e.g.
 *                   cluster member types); names are sanitised to {@code [A-Za-z0-9_]}
 */
public record AnsibleJobTargetDTO(UUID resourceId, List<String> groups) {

    /** Target with the given extra groups. */
    public static AnsibleJobTargetDTO of(UUID resourceId, String... groups) {
        return new AnsibleJobTargetDTO(resourceId, groups.length == 0 ? null : List.of(groups));
    }
}
