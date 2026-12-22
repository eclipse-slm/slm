package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;

import java.util.Set;

/** Starts jobs of its kinds that waited for their production windows. */
public interface GatedResourceJobHandler {

    Set<ResourceJobKind> kinds();

    /**
     * Starts the job now, without the token of the requester ({@link GatedResourceJob#getRequestedBy}), which no
     * longer exists. Throws if it cannot be started; the job then ends as FAILED.
     */
    void start(GatedResourceJob job) throws Exception;
}
