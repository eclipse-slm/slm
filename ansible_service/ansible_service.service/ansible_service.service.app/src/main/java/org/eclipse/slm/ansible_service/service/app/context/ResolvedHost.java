package org.eclipse.slm.ansible_service.service.app.context;

import java.util.List;
import java.util.UUID;

/** Target host with resolved credentials. password/privateKey are secrets and redacted in {@link #toString()}. */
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
    static final String REDACTED = "****";

    static String redact(Object value) {
        return value == null ? null : REDACTED;
    }

    @Override
    public String toString() {
        return "ResolvedHost[name=" + this.name + ", resourceId=" + this.resourceId + ", groups=" + this.groups
                + ", connectionType=" + this.connectionType + ", port=" + this.port + ", username=" + this.username
                + ", password=" + redact(this.password) + ", privateKey=" + redact(this.privateKey)
                + ", local=" + this.local + "]";
    }
}
