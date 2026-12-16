package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.List;
import java.util.UUID;

/**
 * Versions that already ran successfully on a service instance, newest first, without the current one (the first
 * entry is the directly previous version). Without an implementation no rollback is approval-free.
 */
public interface ServiceInstanceVersionHistory {

    List<UUID> versionsRunBefore(UUID serviceInstanceId);
}
