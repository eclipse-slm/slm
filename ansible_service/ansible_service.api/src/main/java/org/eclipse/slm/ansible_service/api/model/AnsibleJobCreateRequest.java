package org.eclipse.slm.ansible_service.api.model;

import java.util.Map;
import java.util.UUID;

public record AnsibleJobCreateRequest(
        AnsibleActionDTO action,
        UUID resourceId,
        String serviceName,
        Map<String, Object> vars,
        Map<String, String> secretVars,
        JobCorrelation correlation
) {
}
