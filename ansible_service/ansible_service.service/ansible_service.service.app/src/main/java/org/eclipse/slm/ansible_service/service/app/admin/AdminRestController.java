package org.eclipse.slm.ansible_service.service.app.admin;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.ansible_service.api.AnsibleAdminRestApi;
import org.eclipse.slm.ansible_service.api.AnsibleAdminRestApiConfig;
import org.eclipse.slm.ansible_service.api.PlaybookContract;
import org.eclipse.slm.ansible_service.api.model.AnsibleImageDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleImagePullRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleImagePullResponse;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.AnsibleServiceConfigDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleServiceStatusDTO;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.ImageUsage;
import org.eclipse.slm.ansible_service.service.app.persistence.StatusCount;
import org.eclipse.slm.ansible_service.service.app.security.Issuers;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Admin endpoints; every request needs the admin role (otherwise 403) and only sees data of the caller's issuer.
 * Errors are written as {@code application/problem+json} by
 * {@link org.eclipse.slm.ansible_service.service.app.jobs.JobRestExceptionHandler}.
 */
@RestController
@RequestMapping(AnsibleAdminRestApiConfig.BASE_PATH)
@Tag(name = AnsibleAdminRestApiConfig.TAG)
public class AdminRestController implements AnsibleAdminRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(AdminRestController.class);

    static final Duration IMAGE_HISTORY = Duration.ofDays(30);
    static final Duration FAILED_WINDOW = Duration.ofHours(24);
    static final String PULLING = "PULLING";

    private final AnsibleJobRepository jobs;
    private final JobContainerLauncher launcher;
    private final AnsibleServiceProperties properties;
    private final JobAccessGuard accessGuard;
    private final ImagePuller puller;
    private final Clock clock;

    @Autowired
    public AdminRestController(AnsibleJobRepository jobs, JobContainerLauncher launcher,
                               AnsibleServiceProperties properties, JobAccessGuard accessGuard,
                               @Qualifier("ansibleResumeExecutor") TaskExecutor executor) {
        this(jobs, launcher, properties, accessGuard, new ImagePuller(launcher, executor), Clock.systemUTC());
    }

    AdminRestController(AnsibleJobRepository jobs, JobContainerLauncher launcher, AnsibleServiceProperties properties,
                        JobAccessGuard accessGuard, ImagePuller puller, Clock clock) {
        this.jobs = jobs;
        this.launcher = launcher;
        this.properties = properties;
        this.accessGuard = accessGuard;
        this.puller = puller;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<AnsibleServiceStatusDTO> getStatus() {
        var issuer = adminIssuer();
        if (issuer == null) {
            return forbidden();
        }
        var counts = new EnumMap<AnsibleJobStatus, Long>(AnsibleJobStatus.class);
        for (var status : AnsibleJobStatus.values()) {
            counts.put(status, 0L);
        }
        for (StatusCount row : this.jobs.countByStatus(issuer)) {
            counts.merge(row.status(), row.count(), Long::sum);
        }
        var failed = this.jobs.countByOwnerIssuerAndStatusAndFinishedAtGreaterThanEqual(issuer,
                AnsibleJobStatus.FAILED, this.clock.instant().minus(FAILED_WINDOW));
        var jobsConfig = this.properties.requireJobs();
        var config = new AnsibleServiceConfigDTO(jobsConfig.defaultImage(), jobsConfig.allowedImagePrefixes(),
                jobsConfig.parallelism(), jobsConfig.maxQueued(), jobsConfig.maxTimeoutMinutes(), jobsConfig.maxCpus(),
                jobsConfig.maxMemoryMb(), jobsConfig.defaultTimeoutMinutes());
        var queued = counts.get(AnsibleJobStatus.PENDING) + counts.get(AnsibleJobStatus.PREPARING);
        return ResponseEntity.ok(new AnsibleServiceStatusDTO(new LinkedHashMap<>(counts), failed,
                counts.get(AnsibleJobStatus.RUNNING), queued, config, PlaybookContract.VERSION));
    }

    @Override
    public ResponseEntity<List<AnsibleImageDTO>> getImages() {
        var issuer = adminIssuer();
        if (issuer == null) {
            return forbidden();
        }
        var defaultImage = this.properties.requireJobs().defaultImage();
        var usage = new LinkedHashMap<String, ImageUsage>();
        this.jobs.findImageUsage(issuer, this.clock.instant().minus(IMAGE_HISTORY)).stream()
                .sorted(Comparator.comparing(ImageUsage::lastUsedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .forEach(u -> usage.put(u.image(), u));
        var images = new ArrayList<String>();
        images.add(defaultImage);
        usage.keySet().stream().filter(i -> !i.equals(defaultImage)).forEach(images::add);
        // images pulled via the admin API stay listed although no job used them (in memory, lost on restart)
        this.puller.pulledImages().stream().filter(i -> !i.equals(defaultImage) && !usage.containsKey(i))
                .forEach(images::add);

        var result = new ArrayList<AnsibleImageDTO>();
        for (var image : images) {
            var used = usage.get(image);
            result.add(new AnsibleImageDTO(image, isPresent(image), used == null ? null : used.lastUsedAt(),
                    used == null ? 0 : used.jobs(), image.equals(defaultImage), this.puller.isPulling(image),
                    this.puller.lastError(image)));
        }
        return ResponseEntity.ok(result);
    }

    @Override
    public ResponseEntity<AnsibleImagePullResponse> pullImage(AnsibleImagePullRequest request) {
        if (adminIssuer() == null) {
            return forbidden();
        }
        var image = request == null ? null : request.image();
        if (!this.properties.requireJobs().isImageAllowed(image)) {
            throw problem(HttpStatus.BAD_REQUEST, "Image is not allowed");
        }
        try {
            if (!this.puller.start(image)) {
                throw problem(HttpStatus.CONFLICT, "Image is already being pulled");
            }
        } catch (TaskRejectedException e) {
            throw problem(HttpStatus.SERVICE_UNAVAILABLE, "Pull could not be started");
        }
        return ResponseEntity.accepted().body(new AnsibleImagePullResponse(image, PULLING));
    }

    private boolean isPresent(String image) {
        try {
            return this.launcher.isImagePresent(image);
        } catch (RuntimeException e) {
            LOG.warn("Checking image presence failed: {}", e.getClass().getSimpleName());
            throw problem(HttpStatus.SERVICE_UNAVAILABLE, "Docker engine not available");
        }
    }

    /** @return the normalised issuer of an admin caller, {@code null} if the caller is no admin with a JWT */
    private String adminIssuer() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken auth) || !this.accessGuard.isAdmin(auth)) {
            return null;
        }
        return Issuers.normalize(auth.getToken().getClaimAsString("iss"));
    }

    private static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }

    private static <T> ResponseEntity<T> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}
