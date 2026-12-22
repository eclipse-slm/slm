package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;

import java.util.Set;

/** Starts jobs of its kinds that waited for their production windows. */
public interface GatedResourceJobHandler {

    Set<ResourceJobKind> kinds();

    /**
     * Starts the job now. Throws if it cannot be started; the job then ends as FAILED.
     *
     * @param token service account acting for the requester, whose own token no longer exists
     * @return what {@link #result} needs to find the started job, kept as {@link GatedResourceJob#getReference}
     */
    String start(GatedResourceJob job, DelayedJobToken token) throws Exception;

    /** How far the started job is. Its payload no longer exists. */
    ResourceChangePlanStatus result(GatedResourceJob job);
}
