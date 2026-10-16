package org.eclipse.slm.ansible_service.service.app.launcher;

import java.time.Duration;
import java.util.List;
import java.util.Map;

public record ContainerSpec(
        String image,
        List<String> command,
        Map<String, String> env,
        String network,
        Double cpus,
        Long memoryMb,
        int uid,
        int gid,
        Duration timeout
) {
}
