package org.eclipse.slm.ansible_service.service.app.context;

import java.util.List;
import java.util.UUID;

/** Target host with resolved credentials. password/privateKey are secrets. */
public record ResolvedHost(
        String name,
        UUID resourceId,
        List<String> groups,
        String connectionType,
        Integer port,
        String username,
        String password,
        String privateKey,
        boolean local
) {
}
