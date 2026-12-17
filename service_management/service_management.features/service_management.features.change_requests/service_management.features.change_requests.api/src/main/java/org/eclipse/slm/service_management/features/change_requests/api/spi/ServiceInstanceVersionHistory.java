package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.List;
import java.util.UUID;

/**
 * Versions that already ran successfully on a service instance, newest first, without the current one (the first
 * entry is the directly previous version), each with the content hash it had when it ran (from the order). Without an
 * implementation no rollback is approval-free.
 */
public interface ServiceInstanceVersionHistory {

    /**
     * @param contentHash content hash of the version when it ran on the instance, null if not recorded
     */
    record RanVersion(UUID serviceOfferingVersionId, String contentHash) {
    }

    List<RanVersion> versionsRunBefore(UUID serviceInstanceId);
}
