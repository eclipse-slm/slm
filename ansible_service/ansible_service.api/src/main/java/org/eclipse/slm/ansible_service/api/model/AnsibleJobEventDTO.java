package org.eclipse.slm.ansible_service.api.model;

import java.time.Instant;

public record AnsibleJobEventDTO(
        int counter,
        String event,
        String host,
        String task,
        boolean failed,
        String stdout,
        Instant created
) {
}
