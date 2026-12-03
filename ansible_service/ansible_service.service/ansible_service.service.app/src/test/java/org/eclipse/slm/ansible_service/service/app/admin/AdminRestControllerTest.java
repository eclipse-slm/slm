package org.eclipse.slm.ansible_service.service.app.admin;

import org.eclipse.slm.ansible_service.api.PlaybookContract;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRestExceptionHandler;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.ImageUsage;
import org.eclipse.slm.ansible_service.service.app.persistence.StatusCount;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminRestControllerTest {

    private static final String ISSUER = "https://kc/realms/slm";
    private static final String DEFAULT_IMAGE = "ghcr.io/eclipse-slm/ee:1";
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    AnsibleJobRepository jobs = mock(AnsibleJobRepository.class);
    JobContainerLauncher launcher = mock(JobContainerLauncher.class);
    /** Collects the pull tasks; tests run them explicitly. */
    List<Runnable> tasks = new ArrayList<>();
    TaskExecutor executor = tasks::add;
    AnsibleServiceProperties properties = new AnsibleServiceProperties(
            new AnsibleServiceProperties.Jobs(2, 20, DEFAULT_IMAGE, List.of("ghcr.io/eclipse-slm/"), 1.0, 1024, 1000,
                    0, "/tmp/repos", 240, 4.0, 8192, 100),
            null, null);
    AdminRestController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminRestController(jobs, launcher, properties, new JobAccessGuard("slm-admin"),
                new ImagePuller(launcher, executor), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new JobRestExceptionHandler()).build();
    }

    private void authenticate(String... roles) {
        var jwt = Jwt.withTokenValue("tok").header("alg", "none").claim("sub", "root").claim("iss", ISSUER + "/")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
    }

    private static String pullBody(String image) {
        return "{\"image\":\"" + image + "\"}";
    }

    // --- 403 ---

    @Test
    void nonAdminGets403OnAllEndpoints() throws Exception {
        authenticate("ROLE_user");

        mvc().perform(get("/admin/status").accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());
        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());
        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(DEFAULT_IMAGE)))
                .andExpect(status().isForbidden());
        assertThat(tasks).isEmpty();
    }

    @Test
    void nonJwtAuthenticationGets403() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("root", null, "ROLE_slm-admin"));

        mvc().perform(get("/admin/status").accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());
    }

    @Test
    void noAuthenticationGets403() throws Exception {
        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());
    }

    // --- status ---

    @Test
    void statusReportsCountsAndConfigForNormalizedIssuer() throws Exception {
        authenticate("ROLE_slm-admin");
        when(jobs.countByStatus(ISSUER)).thenReturn(List.of(new StatusCount(AnsibleJobStatus.RUNNING, 3),
                new StatusCount(AnsibleJobStatus.PENDING, 2), new StatusCount(AnsibleJobStatus.PREPARING, 1),
                new StatusCount(AnsibleJobStatus.FAILED, 7)));
        when(jobs.countByOwnerIssuerAndStatusAndFinishedAtGreaterThanEqual(ISSUER, AnsibleJobStatus.FAILED,
                NOW.minusSeconds(24 * 3600))).thenReturn(4L);

        mvc().perform(get("/admin/status").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobCounts.RUNNING").value(3))
                .andExpect(jsonPath("$.jobCounts.FAILED").value(7))
                .andExpect(jsonPath("$.jobCounts.SUCCESSFUL").value(0))
                .andExpect(jsonPath("$.runningJobs").value(3))
                .andExpect(jsonPath("$.queuedJobs").value(3))
                .andExpect(jsonPath("$.failedLast24h").value(4))
                .andExpect(jsonPath("$.playbookContract").value(PlaybookContract.VERSION))
                .andExpect(jsonPath("$.config.defaultImage").value(DEFAULT_IMAGE))
                .andExpect(jsonPath("$.config.allowedImagePrefixes[0]").value("ghcr.io/eclipse-slm/"))
                .andExpect(jsonPath("$.config.parallelism").value(2))
                .andExpect(jsonPath("$.config.maxQueued").value(100))
                .andExpect(jsonPath("$.config.maxTimeoutMinutes").value(240))
                .andExpect(jsonPath("$.config.maxCpus").value(4.0))
                .andExpect(jsonPath("$.config.maxMemoryMb").value(8192))
                .andExpect(jsonPath("$.config.defaultTimeoutMinutes").value(20))
                .andExpect(jsonPath("$.config.length()").value(8));
    }

    // --- images ---

    @Test
    void imagesListsDefaultFirstThenUsedImages() throws Exception {
        authenticate("ROLE_slm-admin");
        var used = Instant.parse("2026-05-30T10:00:00Z");
        when(jobs.findImageUsage(ISSUER, NOW.minusSeconds(30L * 24 * 3600))).thenReturn(List.of(
                new ImageUsage("ghcr.io/eclipse-slm/old:1", used.minusSeconds(3600), 2),
                new ImageUsage(DEFAULT_IMAGE, used, 5),
                new ImageUsage("ghcr.io/eclipse-slm/new:2", used.plusSeconds(60), 1)));
        when(launcher.isImagePresent(DEFAULT_IMAGE)).thenReturn(true);
        when(launcher.isImagePresent("ghcr.io/eclipse-slm/new:2")).thenReturn(false);

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].image").value(DEFAULT_IMAGE))
                .andExpect(jsonPath("$[0].present").value(true))
                .andExpect(jsonPath("$[0].isDefault").value(true))
                .andExpect(jsonPath("$[0].usedByJobs").value(5))
                .andExpect(jsonPath("$[0].lastUsedAt").exists())
                .andExpect(jsonPath("$[0].pulling").value(false))
                .andExpect(jsonPath("$[1].image").value("ghcr.io/eclipse-slm/new:2"))
                .andExpect(jsonPath("$[1].present").value(false))
                .andExpect(jsonPath("$[1].isDefault").value(false))
                .andExpect(jsonPath("$[2].image").value("ghcr.io/eclipse-slm/old:1"));
    }

    @Test
    void unusedDefaultImageIsListedWithoutUsage() throws Exception {
        authenticate("ROLE_slm-admin");
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of());

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].usedByJobs").value(0))
                .andExpect(jsonPath("$[0].lastUsedAt").doesNotExist());
    }

    @Test
    void dockerFailureOnPresenceCheckIs503NotFalse() throws Exception {
        authenticate("ROLE_slm-admin");
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of());
        when(launcher.isImagePresent(DEFAULT_IMAGE)).thenThrow(new IllegalStateException("socket secret-detail"));

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON)).andExpect(status().isServiceUnavailable());
    }

    // --- pull ---

    @Test
    void pullIsAcceptedAndRunsInBackground() throws Exception {
        authenticate("ROLE_slm-admin");
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of());
        var image = "ghcr.io/eclipse-slm/ee:2";

        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(image)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.image").value(image))
                .andExpect(jsonPath("$.state").value("PULLING"));

        verify(launcher, never()).pullImage(any());
        assertThat(tasks).hasSize(1);
        assertThat(controller.getImages().getBody()).extracting("image").containsExactly(DEFAULT_IMAGE, image);
        tasks.get(0).run();
        verify(launcher).pullImage(image);
    }

    @Test
    void pullingFlagAndLastErrorAreShownInImageList() throws Exception {
        authenticate("ROLE_slm-admin");
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of());

        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(DEFAULT_IMAGE)))
                .andExpect(status().isAccepted());
        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON)).andExpect(jsonPath("$[0].pulling").value(true));

        doThrow(new RuntimeException("password=hunter2 stack")).when(launcher).pullImage(DEFAULT_IMAGE);
        tasks.get(0).run();

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].pulling").value(false))
                .andExpect(jsonPath("$[0].lastPullError").value("Pull failed (RuntimeException)"));

        // a later successful pull clears the error, and a new pull is possible again
        tasks.clear();
        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(DEFAULT_IMAGE)))
                .andExpect(status().isAccepted());
        org.mockito.Mockito.reset(launcher);
        tasks.get(0).run();
        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON)).andExpect(jsonPath("$[0].lastPullError").doesNotExist());
    }

    @Test
    void pulledImagesUnknownToJobHistoryAreListedAfterUsedImages() throws Exception {
        authenticate("ROLE_slm-admin");
        var used = Instant.parse("2026-05-30T10:00:00Z");
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of(
                new ImageUsage("ghcr.io/eclipse-slm/used:1", used, 2)));
        when(launcher.isImagePresent(DEFAULT_IMAGE)).thenReturn(true);
        doThrow(new RuntimeException("x")).when(launcher).pullImage("ghcr.io/eclipse-slm/zzz:1");

        for (var image : List.of("ghcr.io/eclipse-slm/zzz:1", "ghcr.io/eclipse-slm/aaa:1", "ghcr.io/eclipse-slm/used:1")) {
            mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(image)))
                    .andExpect(status().isAccepted());
        }
        tasks.get(0).run(); // zzz fails, aaa and used stay running

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].image").value(DEFAULT_IMAGE))
                .andExpect(jsonPath("$[1].image").value("ghcr.io/eclipse-slm/used:1"))
                .andExpect(jsonPath("$[1].usedByJobs").value(2))
                .andExpect(jsonPath("$[1].pulling").value(true))
                .andExpect(jsonPath("$[2].image").value("ghcr.io/eclipse-slm/aaa:1"))
                .andExpect(jsonPath("$[2].pulling").value(true))
                .andExpect(jsonPath("$[2].present").value(false))
                .andExpect(jsonPath("$[2].usedByJobs").value(0))
                .andExpect(jsonPath("$[2].lastUsedAt").doesNotExist())
                .andExpect(jsonPath("$[3].image").value("ghcr.io/eclipse-slm/zzz:1"))
                .andExpect(jsonPath("$[3].present").value(false))
                .andExpect(jsonPath("$[3].pulling").value(false))
                .andExpect(jsonPath("$[3].lastPullError").value("Pull failed (RuntimeException)"));
    }

    @Test
    void successfullyPulledUnusedImageStaysListedWithoutError() throws Exception {
        authenticate("ROLE_slm-admin");
        var image = "ghcr.io/eclipse-slm/new:1";
        when(jobs.findImageUsage(eq(ISSUER), any())).thenReturn(List.of());
        when(launcher.isImagePresent(image)).thenReturn(true);

        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(image)))
                .andExpect(status().isAccepted());
        tasks.get(0).run();

        mvc().perform(get("/admin/images").accept(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].image").value(image))
                .andExpect(jsonPath("$[1].present").value(true))
                .andExpect(jsonPath("$[1].pulling").value(false))
                .andExpect(jsonPath("$[1].lastPullError").doesNotExist());
    }

    @Test
    void secondConcurrentPullOfSameImageIs409() throws Exception {
        authenticate("ROLE_slm-admin");
        var body = pullBody(DEFAULT_IMAGE);

        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        assertThat(tasks).hasSize(1);
    }

    @Test
    void disallowedImageIs400WithoutEchoingTheInput() throws Exception {
        authenticate("ROLE_slm-admin");

        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON)
                        .content(pullBody("evil.example/malware:1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Image is not allowed"));
        mvc().perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(tasks).isEmpty();
    }

    @Test
    void rejectedExecutorIs503AndReleasesTheImage() throws Exception {
        authenticate("ROLE_slm-admin");
        var rejecting = new AdminRestController(jobs, launcher, properties, new JobAccessGuard("slm-admin"),
                new ImagePuller(launcher, r -> { throw new org.springframework.core.task.TaskRejectedException("full"); }),
                Clock.fixed(NOW, ZoneOffset.UTC));

        for (int i = 0; i < 2; i++) {
            MockMvcBuilders.standaloneSetup(rejecting).setControllerAdvice(new JobRestExceptionHandler()).build()
                    .perform(post("/admin/images/pull").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(pullBody(DEFAULT_IMAGE)))
                    .andExpect(status().isServiceUnavailable());
        }
    }
}
