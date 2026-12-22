package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobLifecycle;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStart;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Evaluates the waiting {@link GatedServiceJob}s (every {@code service-management.job-gates.tick-ms}, default 10 s;
 * each job at the poll interval of its window and at the start of the next calendar window) and starts a job when
 * its window opens: the job is built only now, as system (service account, role slm-system) on behalf of the user
 * who requested it, if they still have the rights for it ({@link RequesterRights}). Before the start the dependencies between service offerings are checked again
 * ({@link OfferingDependencyChecker}, as system; the failure message names no instances and versions, as the
 * requester's rights are not known here): with enforcement ENFORCE a violation fails the job. A job whose
 * deadline passed times out. While the resource management does not tell the state of the window the job keeps waiting. Assumes one replica of the service management, like the
 * job registry.
 */
@Component
public class GatedJobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GatedJobRunner.class);

    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final ProductionWindows productionWindows;
    private final JobGateService jobGateService;
    private final ServiceDeploymentHandler serviceDeploymentHandler;
    private final ServiceUpdateHandler serviceUpdateHandler;
    private final ServiceUndeploymentHandler serviceUndeploymentHandler;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;
    private final ServiceJobRegistry serviceJobRegistry;
    private final List<GatedJobLifecycle> lifecycles;
    private final Clock clock;
    private final OfferingDependencyChecker offeringDependencyChecker;
    private final RequesterRights requesterRights;

    @Autowired
    public GatedJobRunner(GatedServiceJobJpaRepository gatedJobRepository,
                          ProductionWindows productionWindows,
                          JobGateService jobGateService, ServiceDeploymentHandler serviceDeploymentHandler,
                          ServiceUpdateHandler serviceUpdateHandler,
                          ServiceUndeploymentHandler serviceUndeploymentHandler,
                          ServiceInstancePersistence serviceInstancePersistence,
                          ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                          @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication,
                          ServiceJobRegistry serviceJobRegistry, List<GatedJobLifecycle> lifecycles,
                          OfferingDependencyChecker offeringDependencyChecker, RequesterRights requesterRights) {
        this(gatedJobRepository, productionWindows, jobGateService, serviceDeploymentHandler,
                serviceUpdateHandler, serviceUndeploymentHandler, serviceInstancePersistence,
                serviceOfferingVersionHandler, systemAuthentication, serviceJobRegistry, lifecycles,
                offeringDependencyChecker, requesterRights, Clock.systemUTC());
    }

    GatedJobRunner(GatedServiceJobJpaRepository gatedJobRepository, ProductionWindows productionWindows,
                   JobGateService jobGateService,
                   ServiceDeploymentHandler serviceDeploymentHandler, ServiceUpdateHandler serviceUpdateHandler,
                   ServiceUndeploymentHandler serviceUndeploymentHandler,
                   ServiceInstancePersistence serviceInstancePersistence,
                   ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                   Supplier<JwtAuthenticationToken> systemAuthentication, ServiceJobRegistry serviceJobRegistry,
                   List<GatedJobLifecycle> lifecycles, OfferingDependencyChecker offeringDependencyChecker,
                   RequesterRights requesterRights, Clock clock) {
        this.lifecycles = List.copyOf(lifecycles);
        this.gatedJobRepository = gatedJobRepository;
        this.productionWindows = productionWindows;
        this.jobGateService = jobGateService;
        this.serviceDeploymentHandler = serviceDeploymentHandler;
        this.serviceUpdateHandler = serviceUpdateHandler;
        this.serviceUndeploymentHandler = serviceUndeploymentHandler;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.systemAuthentication = systemAuthentication;
        this.serviceJobRegistry = serviceJobRegistry;
        this.clock = clock;
        this.offeringDependencyChecker = offeringDependencyChecker;
        this.requesterRights = requesterRights;
    }

    /**
     * A job that was STARTING when the service management stopped may or may not have been submitted: it is not
     * started again (that could run the operation twice), but ends as FAILED, so the requester checks the instance.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedStarts() {
        for (var job : this.gatedJobRepository.findByState(GatedJobState.STARTING)) {
            try {
                this.jobGateService.finish(job, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                        "Start interrupted by a restart of the service management; check the service instance "
                                + "before requesting the job again");
            } catch (RuntimeException e) {
                LOG.warn("Failing interrupted gated job [id='{}'] failed ({})", job.getId(), e.getClass().getSimpleName());
            }
        }
    }

    @Scheduled(fixedDelayString = "${service-management.job-gates.tick-ms:10000}",
            initialDelayString = "${service-management.job-gates.tick-ms:10000}")
    public void tick() {
        for (var job : this.gatedJobRepository.findByState(GatedJobState.WAITING)) {
            try {
                this.process(job);
            } catch (Exception e) {
                // Class name only: messages of client exceptions may contain tokens
                LOG.warn("Processing gated job [id='{}'] failed ({})", job.getId(), e.getClass().getSimpleName());
            }
        }
    }

    void process(GatedServiceJob listedJob) {
        var job = this.gatedJobRepository.findById(listedJob.getId()).orElse(null);
        if (job == null || job.getState() != GatedJobState.WAITING) {
            return;
        }
        var now = this.clock.instant();
        if (!now.isBefore(job.getDeadline().toInstant())) {
            this.jobGateService.finish(job, GatedJobState.TIMED_OUT, null, JobGateEventType.GATE_TIMEOUT,
                    "Production window did not open before " + job.getDeadline().toInstant()
                            + (job.getLastEvaluation() != null ? " (last: " + job.getLastEvaluation() + ")" : ""));
            return;
        }
        var due = job.getLastEvaluatedAt() == null
                || !now.isBefore(job.getLastEvaluatedAt().toInstant().plusSeconds(job.getPollIntervalSeconds()))
                || (job.getNextWindowStart() != null && !now.isBefore(job.getNextWindowStart().toInstant())
                    && job.getLastEvaluatedAt().before(job.getNextWindowStart()));
        if (!due) {
            return;
        }
        job.setLastEvaluatedAt(Date.from(now));
        final Optional<ProductionWindowState> state;
        try {
            state = this.productionWindows.stateOf(job.getResourceId(), job.getProfileId());
        } catch (ProductionWindows.UnavailableException e) {
            // Unknown is not open: keep waiting, next try at the next poll
            LOG.warn("Gated job [id='{}'] keeps waiting: {}", job.getId(), e.getMessage());
            job.setLastEvaluation("State of the production window unknown, the resource management did not answer");
            this.gatedJobRepository.save(job);
            return;
        }
        if (state.isEmpty()) {
            this.jobGateService.finish(job, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                    "Production window profile '" + job.getProfileId() + "' no longer exists");
            return;
        }
        var evaluation = state.get();
        job.setPollIntervalSeconds(evaluation.pollIntervalSeconds());
        job.setLastEvaluation(evaluation.detail());
        job.setNextWindowStart(evaluation.nextWindowStart() == null ? null : Date.from(evaluation.nextWindowStart()));
        if (!evaluation.open()) {
            this.gatedJobRepository.save(job);
            return;
        }
        this.start(job);
    }

    private void start(GatedServiceJob waitingJob) {
        if (this.serviceJobRegistry.find(ServiceJobRun.key(correlationTypeOf(waitingJob.getType()),
                String.valueOf(waitingJob.getServiceInstanceId()))).isPresent()) {
            // An operation of the same kind is still running on the instance: try again at the next evaluation
            waitingJob.setLastEvaluation("Window open, but another " + waitingJob.getType()
                    + " of the service instance is running");
            this.gatedJobRepository.save(waitingJob);
            return;
        }
        try {
            this.requesterRights.check(waitingJob);
        } catch (GatedJobStartRefusedException e) {
            this.jobGateService.finish(waitingJob, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                    "Start refused: " + e.getMessage());
            return;
        } catch (RuntimeException e) {
            // Unknown is not lost: keep waiting, next try at the next poll
            LOG.warn("Gated job [id='{}'] keeps waiting, rights of the requester unknown ({})", waitingJob.getId(),
                    e.getClass().getSimpleName());
            waitingJob.setLastEvaluation("Window open, but the rights of the requester could not be checked");
            this.gatedJobRepository.save(waitingJob);
            return;
        }
        // Claim the job: fails if it was cancelled or replaced meanwhile (version of the entity)
        final GatedServiceJob job;
        try {
            waitingJob.setState(GatedJobState.STARTING);
            job = this.gatedJobRepository.saveAndFlush(waitingJob);
        } catch (OptimisticLockingFailureException e) {
            LOG.info("Gated job [id='{}'] changed meanwhile (cancelled or replaced), not started", waitingJob.getId());
            return;
        }
        try {
            var system = this.systemAuthentication.get();
            GatedJobStart start = () -> {
                switch (job.getType()) {
                    case DEPLOY -> job.setServiceOrderId(this.startDeployment(job, system));
                    case UPDATE, ROLLBACK -> job.setServiceOrderId(this.startUpdate(job, system));
                    case UNDEPLOY -> this.startUndeployment(job, system);
                }
            };
            // the first lifecycle bean is the outermost
            for (var i = this.lifecycles.size() - 1; i >= 0; i--) {
                var lifecycle = this.lifecycles.get(i);
                var inner = start;
                start = () -> lifecycle.aroundStart(job, inner);
            }
            start.start();
        } catch (GatedJobStartRefusedException e) {
            this.jobGateService.finish(job, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                    "Start refused: " + e.getMessage());
            return;
        } catch (ResponseStatusException e) {
            this.jobGateService.finish(job, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                    "Starting the job failed: " + e.getReason());
            return;
        } catch (Exception e) {
            this.jobGateService.finish(job, GatedJobState.FAILED, null, JobGateEventType.GATE_FAILED,
                    "Starting the job failed (" + e.getClass().getSimpleName() + ")");
            return;
        }
        this.jobGateService.finish(job, GatedJobState.STARTED, null, JobGateEventType.GATE_OPENED,
                "Production window open, " + job.getType() + " started on behalf of " + job.getRequestedBy());
    }

    static String correlationTypeOf(GatedJobType type) {
        return switch (type) {
            case DEPLOY -> ServiceJobRun.CORRELATION_TYPE_DEPLOY;
            case UPDATE, ROLLBACK -> ServiceJobRun.CORRELATION_TYPE_UPDATE;
            case UNDEPLOY -> ServiceJobRun.CORRELATION_TYPE_UNDEPLOY;
        };
    }

    private UUID startDeployment(GatedServiceJob job, JwtAuthenticationToken system) throws Exception {
        var version = this.serviceOfferingVersionHandler.getServiceOfferingVersionById(job.getServiceOfferingId(),
                job.getServiceOfferingVersionId());
        // Checked when the job was requested; again now, the instances may have changed while the job waited (as system,
        // but the message tells nothing the requester might not see)
        this.offeringDependencyChecker.checkAndEnforceOnBehalf(version, job.getResourceId(), UserContext.fromJwt(system));
        var order = new ServiceOrder();
        order.setServiceInstanceId(job.getServiceInstanceId());
        order.setDeploymentCapabilityServiceId(job.getDeploymentCapabilityServiceId());
        order.setServiceOptionValues(job.getServiceOptionValues() == null ? new ArrayList<>()
                : new ArrayList<>(job.getServiceOptionValues()));
        order.setReason(job.getReason());
        order.setOnBehalfOf(job.getRequestedBy());
        order.setChangeRequestId(job.getChangeRequestId());
        order.setOwners(job.getOwners() == null ? null : new ArrayList<>(job.getOwners()));
        order.setOperators(job.getOperators() == null ? null : new ArrayList<>(job.getOperators()));
        return this.serviceDeploymentHandler.deployServiceOfferingToResource(system, version, order).getServiceOrder().getId();
    }

    private UUID startUpdate(GatedServiceJob job, JwtAuthenticationToken system) throws Exception {
        var instance = this.serviceInstancePersistence.getByIdUnfiltered(job.getServiceInstanceId())
                .orElseThrow(() -> new IllegalStateException("Service instance no longer exists"));
        var version = this.serviceOfferingVersionHandler.getServiceOfferingVersionById(instance.getServiceOfferingId(),
                job.getServiceOfferingVersionId());
        // Checked when the job was requested; again now, the instances may have changed while the job waited (as system,
        // but the message tells nothing the requester might not see)
        this.offeringDependencyChecker.checkVersionChangeAndEnforceOnBehalf(instance, version,
                UserContext.fromJwt(system));
        var type = job.getType() == GatedJobType.ROLLBACK
                ? ServiceOrderType.ROLLBACK : ServiceOrderType.UPDATE;
        return this.serviceUpdateHandler.updateServiceInstance(system, instance, version, type, job.getReason(),
                job.getRequestedBy(), job.getChangeRequestId(), job.getServiceOptionValues()).getServiceOrder().getId();
    }

    private void startUndeployment(GatedServiceJob job, JwtAuthenticationToken system) throws Exception {
        var instance = this.serviceInstancePersistence.getByIdUnfiltered(job.getServiceInstanceId())
                .orElseThrow(() -> new IllegalStateException("Service instance no longer exists"));
        // Checked when the job was requested; again now, the dependents may have changed while the job waited
        this.offeringDependencyChecker.checkRemovalAndEnforceOnBehalf(instance, UserContext.fromJwt(system));
        this.serviceUndeploymentHandler.deleteService(system, instance, job.getRequestedBy(), job.getChangeRequestId());
    }
}
