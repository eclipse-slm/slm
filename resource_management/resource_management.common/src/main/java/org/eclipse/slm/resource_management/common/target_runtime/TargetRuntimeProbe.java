package org.eclipse.slm.resource_management.common.target_runtime;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.UUID;

/**
 * Starts the target runtime probe on a resource: the profilers that are marked to run on a new remote access
 * (implemented by the profiler feature). Read-only by contract of those profilers.
 */
public interface TargetRuntimeProbe {

    /**
     * Starts the probe profilers on the resource; the result arrives later as profiler job event. Never throws: problems
     * are logged.
     *
     * @param resourceId the resource
     * @param jwt        identity used to look up the remote accesses and to submit the jobs (the ansible_service
     *                   checks the caller's access to the resource)
     * @return the number of started jobs
     */
    int probe(UUID resourceId, JwtAuthenticationToken jwt);
}
