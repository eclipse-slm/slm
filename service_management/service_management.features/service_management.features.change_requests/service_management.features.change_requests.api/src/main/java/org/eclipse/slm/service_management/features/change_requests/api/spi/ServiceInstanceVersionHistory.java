package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.List;
import java.util.UUID;

/**
 * Versions that already ran successfully on a service instance, newest first, without the current one, each with the
 * content hash it had when it ran (from the order). The directly previous version (the one a rollback without a
 * target goes back to) is marked; if none of its runs passed the post-deployment check, its content hash is null (a
 * person decides). Without an implementation no rollback is approval-free.
 */
public interface ServiceInstanceVersionHistory {

    /**
     * @param contentHash      content hash of the version when it ran on the instance, null if not recorded
     * @param directlyPrevious true only for the directly previous version; there is none, e.g., right after a
     *                         rollback to the first version
     */
    record RanVersion(UUID serviceOfferingVersionId, String contentHash, boolean directlyPrevious) {
    }

    List<RanVersion> versionsRunBefore(UUID serviceInstanceId);
}
