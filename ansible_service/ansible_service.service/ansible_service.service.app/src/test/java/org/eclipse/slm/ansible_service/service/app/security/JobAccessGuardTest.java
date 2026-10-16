package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;

class JobAccessGuardTest {

    private final JobAccessGuard guard = new JobAccessGuard("slm-admin");

    private AnsibleJobEntity job(String owner) {
        var job = new AnsibleJobEntity();
        job.setOwner(owner);
        return job;
    }

    @Test
    void ownerHasAccess() {
        var auth = new TestingAuthenticationToken("alice", null);
        assertThat(guard.canAccess(job("alice"), "alice", auth)).isTrue();
        assertThat(guard.canAccess(job("bob"), "alice", auth)).isFalse();
    }

    @Test
    void adminHasAccessToAll() {
        var auth = new TestingAuthenticationToken("root", null, "ROLE_slm-admin");
        assertThat(guard.canAccess(job("bob"), "root", auth)).isTrue();
        assertThat(guard.isAdmin(auth)).isTrue();
    }
}
