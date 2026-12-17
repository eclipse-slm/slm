package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.UUID;

/** Completes an executing change request whose handler reports the end itself (e.g. a rollout). */
public interface ChangeRequestCompletion {

    void complete(UUID changeRequestId, boolean succeeded, String detail);
}
