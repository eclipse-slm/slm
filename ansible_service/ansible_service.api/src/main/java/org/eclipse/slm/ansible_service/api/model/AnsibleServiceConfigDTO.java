package org.eclipse.slm.ansible_service.api.model;

import java.util.List;

/** Non-secret settings of the service. */
public record AnsibleServiceConfigDTO(
        String defaultImage,
        List<String> allowedImagePrefixes,
        int parallelism,
        int maxQueued,
        int maxTimeoutMinutes,
        double maxCpus,
        long maxMemoryMb,
        int defaultTimeoutMinutes
) {
}
