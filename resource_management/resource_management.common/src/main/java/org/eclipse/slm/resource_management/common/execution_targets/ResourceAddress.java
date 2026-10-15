package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.Optional;

/** Address data of a resource, independent of the backing registry (Consul today, RM database later). */
public record ResourceAddress(String ip, String hostname) {

    /** The IP if not blank, otherwise the hostname if not blank, otherwise empty. */
    public Optional<String> preferred() {
        if (ip != null && !ip.isBlank()) {
            return Optional.of(ip);
        }
        if (hostname != null && !hostname.isBlank()) {
            return Optional.of(hostname);
        }
        return Optional.empty();
    }
}
