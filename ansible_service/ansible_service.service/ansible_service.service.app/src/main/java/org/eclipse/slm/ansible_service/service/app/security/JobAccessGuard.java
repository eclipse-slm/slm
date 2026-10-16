package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.springframework.security.core.Authentication;

/**
 * Decides who may see a job. Jobs are scoped to the issuer (tenant/realm) of their owner: the owner (same issuer and
 * subject) and admins of the same issuer have access; nobody has access across issuers.
 */
public class JobAccessGuard {

    private final String adminAuthority;

    public JobAccessGuard(String adminRole) {
        if (adminRole == null || adminRole.isBlank()) {
            throw new IllegalArgumentException("adminRole must not be blank");
        }
        this.adminAuthority = "ROLE_" + adminRole;
    }

    /** True if the authentication carries the authority {@code "ROLE_" + adminRole}. */
    public boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> this.adminAuthority.equals(a.getAuthority()));
    }

    public boolean canAccess(AnsibleJobEntity job, String subject, String issuer, Authentication authentication) {
        if (job == null || !Issuers.same(job.getOwnerIssuer(), issuer)) {
            return false;
        }
        var owner = subject != null && !subject.isBlank() && subject.equals(job.getOwner());
        return owner || isAdmin(authentication);
    }
}
