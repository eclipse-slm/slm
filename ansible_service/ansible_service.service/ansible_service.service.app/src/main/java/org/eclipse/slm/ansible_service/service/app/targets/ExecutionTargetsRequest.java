package org.eclipse.slm.ansible_service.service.app.targets;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * JSON-compatible with ExecutionTargetsRequestDTO of resource management.
 * {@code additionalResourceIds} is omitted from the JSON when null.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionTargetsRequest(UUID resourceId, String serviceName, Set<String> connectionTypes,
                                      List<UUID> additionalResourceIds) {

    public ExecutionTargetsRequest(UUID resourceId, String serviceName, Set<String> connectionTypes) {
        this(resourceId, serviceName, connectionTypes, null);
    }
}
