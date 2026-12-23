package org.eclipse.slm.resource_management.common.jobguard;

/**
 * Common entry point checked by the resource management before it starts a job on targets (capability install and
 * uninstall, clusters, firmware update, profilers, discovery). Called at the start of the public job start methods,
 * before anything is created, with the security context of the request.
 * <ul>
 *     <li>Who: the caller needs the role {@code slm-operator} (or an API key); agents ({@code slm-agent}), devices
 *     ({@code slm-device}) and configured agent clients never start jobs
 *     ({@link org.eclipse.slm.common.restserver.access.SlmOperatorAccess}). Calls without authentication are internal
 *     flows of the resource management and pass.</li>
 *     <li>Change control (setting of the service management): a job that changes a resource under change control needs
 *     an approved change request, also for admins ({@link #needsApproval}). Agents may request such a job, because it
 *     does not start before a person approved it.</li>
 * </ul>
 */
public interface ResourceJobGuard {

    /**
     * For jobs that change their targets.
     *
     * @return whether the job has to wait for the approval of a change request; false: it may start
     * @throws org.springframework.security.access.AccessDeniedException (403) if the caller may not request the job
     * @throws org.springframework.web.server.ResponseStatusException    (503) if the change control setting is unknown
     */
    boolean needsApproval(ResourceOperation operation);

    /**
     * For operations that run no job on the targets (e.g. register a capability without installing it), so that there is
     * nothing to approve, and for jobs that only read: on a resource under change control only admins may change what
     * the SLM knows about it.
     *
     * @throws org.springframework.security.access.AccessDeniedException (403) if the caller may not start jobs
     * @throws ResourceUnderChangeControlException (409) if a target is under change control
     */
    void check(ResourceOperation operation);
}
