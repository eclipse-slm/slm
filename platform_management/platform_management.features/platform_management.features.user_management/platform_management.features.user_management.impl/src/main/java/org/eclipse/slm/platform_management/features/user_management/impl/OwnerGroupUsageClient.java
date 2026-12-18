package org.eclipse.slm.platform_management.features.user_management.impl;

import java.util.Map;

/** Objects per type that a group owns in the other SLM services (resource management, service management). */
public interface OwnerGroupUsageClient {

    /**
     * Usage per service, e.g. {@code {"resource-management": {"RESOURCE": 2}}}; services in which the group owns
     * nothing are left out.
     *
     * @throws IllegalStateException if a service cannot be asked: the caller must then assume the group is in use
     */
    Map<String, Map<String, Long>> getUsage(String fullPathGroupId);
}
