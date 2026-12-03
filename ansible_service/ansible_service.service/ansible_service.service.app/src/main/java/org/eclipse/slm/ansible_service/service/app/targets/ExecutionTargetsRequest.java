package org.eclipse.slm.ansible_service.service.app.targets;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;

import java.util.List;
import java.util.Set;

/** JSON-compatible with ExecutionTargetsRequestDTO of resource management. */
public record ExecutionTargetsRequest(List<AnsibleJobTargetDTO> targets, String serviceName,
                                      Set<String> connectionTypes) {
}
