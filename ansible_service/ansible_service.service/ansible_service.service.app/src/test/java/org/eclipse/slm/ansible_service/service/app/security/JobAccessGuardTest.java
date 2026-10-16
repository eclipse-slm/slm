package org.eclipse.slm.ansible_service.service.app.security;

import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;

class JobAccessGuardTest {

    private static final String TENANT_A = "https://kc.example/realms/tenant-a";
    private static final String TENANT_B = "https://kc.example/realms/tenant-b";

    private final JobAccessGuard guard = new JobAccessGuard("slm-admin");

    private static AnsibleJobEntity job(String issuer, String owner) {
        var job = new AnsibleJobEntity();
        job.setOwnerIssuer(issuer);
        job.setOwner(owner);
        return job;
    }

    private static TestingAuthenticationToken plain(String name) {
        return new TestingAuthenticationToken(name, null);
    }

    private static TestingAuthenticationToken admin(String name) {
        return new TestingAuthenticationToken(name, null, "ROLE_slm-admin");
    }

    @Test
    void ownerOfSameIssuerHasAccess() {
        assertThat(guard.canAccess(job(TENANT_A, "alice"), "alice", TENANT_A, plain("alice"))).isTrue();
    }

    @Test
    void ownerIssuerComparedIgnoringTrailingSlash() {
        assertThat(guard.canAccess(job(TENANT_A, "alice"), "alice", TENANT_A + "/", plain("alice"))).isTrue();
    }

    @Test
    void otherSubjectDenied() {
        assertThat(guard.canAccess(job(TENANT_A, "bob"), "alice", TENANT_A, plain("alice"))).isFalse();
    }

    @Test
    void sameSubjectFromOtherIssuerDenied() {
        assertThat(guard.canAccess(job(TENANT_A, "alice"), "alice", TENANT_B, plain("alice"))).isFalse();
    }

    @Test
    void missingValuesDenied() {
        assertThat(guard.canAccess(job(null, "alice"), "alice", TENANT_A, plain("alice"))).isFalse();
        assertThat(guard.canAccess(job(TENANT_A, null), "alice", TENANT_A, plain("alice"))).isFalse();
        assertThat(guard.canAccess(job(TENANT_A, "alice"), null, TENANT_A, plain("alice"))).isFalse();
        assertThat(guard.canAccess(job(TENANT_A, "alice"), "alice", null, plain("alice"))).isFalse();
        assertThat(guard.canAccess(job(null, "bob"), "root", null, admin("root"))).isFalse();
    }

    @Test
    void adminHasAccessToJobsOfSameIssuer() {
        assertThat(guard.canAccess(job(TENANT_A, "bob"), "root", TENANT_A, admin("root"))).isTrue();
        assertThat(guard.isAdmin(admin("root"))).isTrue();
    }

    @Test
    void adminOfOtherIssuerDenied() {
        assertThat(guard.canAccess(job(TENANT_A, "bob"), "root", TENANT_B, admin("root"))).isFalse();
    }

    @Test
    void nonAdminWithUnrelatedRoleDenied() {
        var auth = new TestingAuthenticationToken("alice", null, "ROLE_slm-user", "ROLE_slm-admin-light");

        assertThat(guard.isAdmin(auth)).isFalse();
        assertThat(guard.canAccess(job(TENANT_A, "bob"), "alice", TENANT_A, auth)).isFalse();
    }

    @Test
    void bareRoleWithoutPrefixIsNotAdmin() {
        var auth = new TestingAuthenticationToken("alice", null, "slm-admin");

        assertThat(guard.isAdmin(auth)).isFalse();
        assertThat(guard.canAccess(job(TENANT_A, "bob"), "alice", TENANT_A, auth)).isFalse();
    }
}
