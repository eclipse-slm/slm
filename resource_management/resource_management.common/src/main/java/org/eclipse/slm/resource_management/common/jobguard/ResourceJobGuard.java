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
 *     <li>Change control: if the job changes a resource that is under change control (setting of the service
 *     management), it is refused with 409, because change requests do not cover jobs of the resource management yet.
 *     Admins ({@code slm-admin}) pass; this is logged.</li>
 * </ul>
 * Further checks before resource jobs (e.g. production windows) belong here as well.
 */
public interface ResourceJobGuard {

    /**
     * @throws org.springframework.security.access.AccessDeniedException (403) if the caller may not start jobs
     * @throws ResourceUnderChangeControlException (409) if a target is under change control
     */
    void check(ResourceOperation operation);
}
