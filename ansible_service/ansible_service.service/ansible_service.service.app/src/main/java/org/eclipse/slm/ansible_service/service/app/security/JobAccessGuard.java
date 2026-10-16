package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.springframework.security.core.Authentication;

public class JobAccessGuard {

    private final String adminRole;

    public JobAccessGuard(String adminRole) {
        this.adminRole = adminRole;
    }

    public boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + adminRole) || a.getAuthority().equals(adminRole));
    }

    public boolean canAccess(AnsibleJobEntity job, String subject, Authentication authentication) {
        return job.getOwner().equals(subject) || isAdmin(authentication);
    }
}
