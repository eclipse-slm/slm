package org.eclipse.slm.ansible_service.api.model;

import java.util.List;
import java.util.Set;

public record AnsibleActionDTO(
        String repo,
        String ref,
        String playbook,
        String image,
        Set<String> connectionTypes,
        List<NamedSecretRef> secretRefs,
        VaultSecretRef repoCredentialRef,
        boolean tokenAccess,
        Integer timeoutMinutes,
        ContainerResources resources
) {
}
