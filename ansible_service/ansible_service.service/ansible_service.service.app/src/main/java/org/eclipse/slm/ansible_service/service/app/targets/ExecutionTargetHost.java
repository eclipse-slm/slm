package org.eclipse.slm.ansible_service.service.app.targets;

import java.util.List;
import java.util.UUID;

/** JSON-compatible with ExecutionTargetHostDTO of resource management. Contains only a credential reference. */
public record ExecutionTargetHost(String name, UUID resourceId, List<String> groups, String connectionType,
                                  Integer port, String username, UUID credentialId, boolean local) {
}
