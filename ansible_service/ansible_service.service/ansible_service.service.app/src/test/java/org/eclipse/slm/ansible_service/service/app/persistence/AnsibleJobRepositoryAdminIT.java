package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Queries of the admin endpoints (status counts, failed jobs of the last 24 hours, image usage). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@TestPropertySource(locations = "classpath:consul-offline.properties")
@Testcontainers
class AnsibleJobRepositoryAdminIT {

    private static final String TENANT_A = "https://kc.example/realms/tenant-a";
    private static final String TENANT_B = "https://kc.example/realms/tenant-b";
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    @Container
    static MariaDBContainer<?> db = new MariaDBContainer<>("mariadb:11.4");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", db::getJdbcUrl);
        r.add("spring.datasource.username", db::getUsername);
        r.add("spring.datasource.password", db::getPassword);
    }

    @Autowired AnsibleJobRepository jobs;

    private void save(String issuer, AnsibleJobStatus status, String image, Instant createdAt, Instant finishedAt) {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(issuer);
        job.setOwner("user-1");
        job.setStatus(status);
        job.setRepo("https://git.example/r.git");
        job.setRef("main");
        job.setPlaybook("p.yml");
        job.setImage(image);
        job.setCreatedAt(createdAt);
        job.setFinishedAt(finishedAt);
        jobs.saveAndFlush(job);
    }

    @Test
    void countsPerStatusAreScopedToIssuer() {
        save(TENANT_A, AnsibleJobStatus.RUNNING, "i", NOW, null);
        save(TENANT_A, AnsibleJobStatus.RUNNING, "i", NOW, null);
        save(TENANT_A, AnsibleJobStatus.FAILED, "i", NOW, NOW);
        save(TENANT_B, AnsibleJobStatus.RUNNING, "i", NOW, null);

        var counts = jobs.countByStatus(TENANT_A);

        assertThat(counts).containsExactlyInAnyOrder(new StatusCount(AnsibleJobStatus.RUNNING, 2),
                new StatusCount(AnsibleJobStatus.FAILED, 1));
    }

    @Test
    void failedSinceCountsOnlyFailedJobsOfIssuerFinishedInWindow() {
        var since = NOW.minusSeconds(24 * 3600);
        save(TENANT_A, AnsibleJobStatus.FAILED, "i", NOW, NOW);
        save(TENANT_A, AnsibleJobStatus.FAILED, "i", NOW, since);
        save(TENANT_A, AnsibleJobStatus.FAILED, "i", NOW, since.minusSeconds(1));
        save(TENANT_A, AnsibleJobStatus.SUCCESSFUL, "i", NOW, NOW);
        save(TENANT_B, AnsibleJobStatus.FAILED, "i", NOW, NOW);

        assertThat(jobs.countByOwnerIssuerAndStatusAndFinishedAtGreaterThanEqual(TENANT_A, AnsibleJobStatus.FAILED,
                since)).isEqualTo(2);
    }

    @Test
    void imageUsageGroupsByImageWithinWindowAndIssuer() {
        var since = NOW.minusSeconds(30L * 24 * 3600);
        save(TENANT_A, AnsibleJobStatus.SUCCESSFUL, "img:1", NOW.minusSeconds(100), NOW);
        save(TENANT_A, AnsibleJobStatus.SUCCESSFUL, "img:1", NOW, NOW);
        save(TENANT_A, AnsibleJobStatus.SUCCESSFUL, "img:2", since, NOW);
        save(TENANT_A, AnsibleJobStatus.SUCCESSFUL, "img:old", since.minusSeconds(1), NOW);
        save(TENANT_B, AnsibleJobStatus.SUCCESSFUL, "img:other", NOW, NOW);

        var usage = jobs.findImageUsage(TENANT_A, since);

        assertThat(usage).extracting(ImageUsage::image).containsExactlyInAnyOrder("img:1", "img:2");
        var first = usage.stream().filter(u -> u.image().equals("img:1")).findFirst().orElseThrow();
        assertThat(first.jobs()).isEqualTo(2);
        assertThat(first.lastUsedAt()).isEqualTo(NOW);
    }
}
