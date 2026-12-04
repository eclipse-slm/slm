package org.eclipse.slm.ansible_service.service.app.launcher;

import org.eclipse.slm.ansible_service.api.model.HostRecap;

import java.time.Instant;
import java.util.Map;

public record RunnerEvent(
        int counter,
        String event,
        String host,
        String task,
        boolean failed,
        String stdout,
        Instant created,
        Map<String, Object> artifactData,
        Map<String, HostRecap> recap
) {
    public boolean isStats() {
        return "playbook_on_stats".equals(event);
    }
}
