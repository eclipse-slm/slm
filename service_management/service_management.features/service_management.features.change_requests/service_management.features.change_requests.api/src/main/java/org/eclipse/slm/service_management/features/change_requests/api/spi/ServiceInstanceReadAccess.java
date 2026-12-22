package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.springframework.security.core.Authentication;

import java.util.UUID;

/** Whether a caller may read a service instance; counterpart of {@link ServiceInstanceTargets} with access check. */
public interface ServiceInstanceReadAccess {

    /** False if the instance does not exist or the caller has no access to it. */
    boolean mayRead(UUID serviceInstanceId, Authentication caller);
}
