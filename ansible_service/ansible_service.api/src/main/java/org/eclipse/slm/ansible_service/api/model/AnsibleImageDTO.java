package org.eclipse.slm.ansible_service.api.model;

import java.time.Instant;

/**
 * An execution environment image. {@code present}: available on the Docker engine; {@code pulling}: a pull is running
 * on this instance; {@code lastPullError}: short message of the last failed pull since the service started.
 */
public record AnsibleImageDTO(
        String image,
        boolean present,
        Instant lastUsedAt,
        long usedByJobs,
        boolean isDefault,
        boolean pulling,
        String lastPullError
) {
}
