package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.UUID;

/** @param credentialPath path of the credential in the Vault engine {@code credentials}, null without credential */
public record ExecutionTargetHostDTO(
        String name,
        UUID resourceId,
        List<String> groups,
        String connectionType,
        Integer port,
        String username,
        UUID credentialId,
        String credentialPath,
        boolean local
) {
}
