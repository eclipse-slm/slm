package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Mocked collaborators of the rollout classes: an offering with versions 1.0.0 / 2.0.0, instances deployed with 1.0.0
 * (one successful DEPLOY order each), a fake job registry (an update / rollback call registers an
 * {@link UpdateJobRun}), an in-memory order repository and a fake change request service
 * ({@link FakeChangeRequests}) that approves and executes the rollout's change request right away unless
 * {@link FakeChangeRequests#autoApprove} is false.
 */
class RolloutTestFixture {

    static final String CREATOR = "creator-uuid";
    static final String OTHER_USER = "other-uuid";
    static final int MAX_PARALLEL = 20;
    static final int MAX_TARGETS = 5;
    static final int AGENT_MAX_TARGETS = 2;
    static final int MAX_PAGE_SIZE = 50;

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-15T10:00:00Z"));

    final ServiceInstancesHandler serviceInstancesHandler = mock(ServiceInstancesHandler.class);
    final ServiceOfferingHandler serviceOfferingHandler = mock(ServiceOfferingHandler.class);
    /** Dependency check between service offerings: no violations unless a test stubs some (enforcement ENFORCE). */
    final org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker
            dependencyChecker = mock(org.eclipse.slm.service_management.features.service_deployment.impl.dependencies
            .OfferingDependencyChecker.class);
    final ServiceRolloutJpaRepository rolloutRepository = mock(ServiceRolloutJpaRepository.class);
    final ServiceJobRegistry serviceJobRegistry = mock(ServiceJobRegistry.class);
    final ServiceOrderJpaRepository orderRepository = mock(ServiceOrderJpaRepository.class);
    final org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository
            gatedJobRepository = mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates
            .GatedServiceJobJpaRepository.class);
    final org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService jobGateService =
            mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService.class);
    final ServiceRolloutGates gates = new ServiceRolloutGates(gatedJobRepository, jobGateService);

    /** Instances whose resource has a closed production window: their update / rollback waits (gated job). */
    final java.util.Set<UUID> closedWindows = new java.util.HashSet<>();
    final Map<UUID, GatedServiceJob> gatedJobs = new LinkedHashMap<>();

    final Map<String, ServiceJobRun> runs = new ConcurrentHashMap<>();
    final Map<UUID, ServiceOrder> orders = new ConcurrentHashMap<>();
    final Map<UUID, ServiceRollout> rollouts = new LinkedHashMap<>();
    /** State of each rollout as last saved (the stored rollout is the same object the code changes). */
    final Map<UUID, org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState> savedStates =
            new HashMap<>();
    /** Post-deployment verification per service order (default: none). */
    final Map<UUID, ServiceRolloutTargetVerification.Result> verifications = new ConcurrentHashMap<>();
    /** Execution scope seen by each started update / rollback. */
    final List<Optional<ChangeRequestExecutionScope.Execution>> scopes = new CopyOnWriteArrayList<>();

    final ServiceOffering offering = new ServiceOffering(UUID.randomUUID());
    final ServiceOfferingVersion v1;
    final ServiceOfferingVersion v2;
    final List<ServiceInstance> instances = new ArrayList<>();

    /** Token of the SLM's service account (realm role slm-system). */
    final JwtAuthenticationToken system;

    final FakeChangeRequests changeRequests = new FakeChangeRequests();
    final ServiceRolloutPlanner planner;
    final ServiceRolloutExecutor executor;
    final ServiceRolloutHandler handler;
    final ServiceRolloutChangeRequestActionHandler actionHandler;

    @SuppressWarnings("unchecked")
    RolloutTestFixture(int instanceCount) throws Exception {
        v1 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", new DockerContainerDeploymentDefinition());
        v2 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0", new DockerContainerDeploymentDefinition());
        offering.setName("Offering");
        offering.getVersions().add(v1);
        offering.getVersions().add(v2);
        when(serviceOfferingHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        system = jwt("system-uuid", Duration.ofMinutes(5), List.of("ROLE_slm-system"));

        for (int i = 0; i < instanceCount; i++) {
            var instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                    UUID.randomUUID(), offering.getId(), v1.getId(), new ArrayList<>(), new ArrayList<>());
            instances.add(instance);
            // every instance was deployed with v1 (and never ran on v2)
            addOrder(instance.getId(), v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL);
        }
        when(serviceInstancesHandler.getServiceInstancesOfUser(any())).thenAnswer(inv -> List.copyOf(instances));
        when(serviceInstancesHandler.getServiceInstanceOfUser(any(), any())).thenAnswer(inv -> instance(inv.getArgument(0)));
        when(serviceInstancesHandler.getServiceInstancesOfUser(any(), any())).thenAnswer(inv -> List.copyOf(instances));
        when(serviceInstancesHandler.getServiceInstanceOfUser(any(), any(), any())).thenAnswer(inv -> instance(inv.getArgument(0)));
        when(serviceInstancesHandler.getOrdersOfServiceInstance(any(UUID.class))).thenAnswer(inv ->
                ordersOf(inv.getArgument(0)));

        doAnswer(inv -> {
            scopes.add(ChangeRequestExecutionScope.current());
            return gateOrStart(inv.getArgument(0), inv.getArgument(1), GatedJobType.UPDATE, inv.getArgument(3),
                    inv.getArgument(4));
        }).when(serviceInstancesHandler).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
        doAnswer(inv -> {
            scopes.add(ChangeRequestExecutionScope.current());
            return gateOrStart(inv.getArgument(0), inv.getArgument(1), GatedJobType.ROLLBACK, inv.getArgument(3),
                    inv.getArgument(4));
        }).when(serviceInstancesHandler).rollbackServiceInstance(any(), any(), any(), any(), any(), any());

        when(gatedJobRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(gatedJobs.get(inv.<UUID>getArgument(0))));
        when(gatedJobRepository.findByServiceInstanceIdAndState(any(), any())).thenAnswer(inv -> gatedJobs.values().stream()
                .filter(j -> inv.getArgument(0).equals(j.getServiceInstanceId()) && j.getState() == inv.getArgument(1))
                .toList());
        when(jobGateService.cancel(any(), any())).thenAnswer(inv -> {
            var job = gatedJobs.get(inv.<UUID>getArgument(0));
            if (job == null) {
                return Optional.empty();
            }
            if (job.getState() != GatedJobState.WAITING) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "only waiting jobs can be cancelled");
            }
            job.setState(GatedJobState.CANCELLED);
            job.setCancelledBy(inv.getArgument(1));
            return Optional.of(job);
        });

        when(serviceJobRegistry.find(anyString())).thenAnswer(inv -> Optional.ofNullable(runs.get(inv.<String>getArgument(0))));
        when(orderRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(orders.get(inv.<UUID>getArgument(0))));
        when(orderRepository.findByServiceInstanceId(any())).thenAnswer(inv -> ordersOf(inv.getArgument(0)));

        when(rolloutRepository.save(any())).thenAnswer(inv -> {
            ServiceRollout r = inv.getArgument(0);
            rollouts.put(r.getId(), r);
            savedStates.put(r.getId(), r.getState());
            return r;
        });
        when(rolloutRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(rollouts.get(inv.<UUID>getArgument(0))));
        doAnswer(inv -> rollouts.remove(inv.<UUID>getArgument(0))).when(rolloutRepository).deleteById(any());
        when(rolloutRepository.findServiceInstanceIdsOfTargets(any(), any())).thenReturn(List.of());

        when(dependencyChecker.getEnforcement()).thenReturn(
                org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement.ENFORCE);
        planner = new ServiceRolloutPlanner(serviceInstancesHandler, serviceOfferingHandler, rolloutRepository,
                dependencyChecker, MAX_PARALLEL, MAX_TARGETS, AGENT_MAX_TARGETS);
        ObjectProvider<ChangeRequestQueries> queries = mock(ObjectProvider.class);
        when(queries.getIfAvailable()).thenReturn(changeRequests);
        actionHandler = new ServiceRolloutChangeRequestActionHandler(rolloutRepository, planner, queries, gates, clock);
        executor = new ServiceRolloutExecutor(rolloutRepository, planner, serviceInstancesHandler,
                serviceOfferingHandler, serviceJobRegistry, orderRepository,
                orderId -> verifications.getOrDefault(orderId,
                        ServiceRolloutTargetVerification.Result.of(ServiceRolloutTargetVerification.Outcome.NONE)),
                changeRequests, changeRequests, gates, () -> system, clock);
        handler = new ServiceRolloutHandler(rolloutRepository, planner, changeRequests, changeRequests,
                serviceInstancesHandler, gates, MAX_PAGE_SIZE, clock);
    }

    ServiceInstance instance(UUID id) throws Exception {
        return instances.stream().filter(i -> i.getId().equals(id)).findFirst()
                .orElseThrow(() -> new org.eclipse.slm.service_management.features.service_deployment.api
                        .serviceinstances.ServiceInstanceNotFoundException(id));
    }

    List<ServiceOrder> ordersOf(UUID instanceId) {
        return orders.values().stream().filter(o -> instanceId.equals(o.getServiceInstanceId())).toList();
    }

    /** A finished order of the instance, one second after the last one. */
    ServiceOrder addOrder(UUID instanceId, ServiceOfferingVersion version, ServiceOrderType type, ServiceOrderResult result) {
        var order = new ServiceOrder();
        order.setServiceInstanceId(instanceId);
        order.setServiceOfferingVersionId(version.getId());
        order.setContentHash(version.getContentHash());
        order.setType(type);
        order.setServiceOrderResult(result);
        var last = ordersOf(instanceId).stream().map(ServiceOrder::getCreated).max(Date::compareTo)
                .orElse(Date.from(clock.instant().minusSeconds(3600)));
        order.setCreated(new Date(last.getTime() + 1000));
        orders.put(order.getId(), order);
        return order;
    }

    /** As the service instances handler since the production windows: waits if the window is closed, else starts. */
    private Optional<GatedServiceJob> gateOrStart(UUID instanceId, UUID versionId, GatedJobType type, String onBehalfOf,
                                                  UUID changeRequestId) {
        if (closedWindows.contains(instanceId)) {
            var job = new GatedServiceJob(UUID.randomUUID());
            job.setType(type);
            job.setState(GatedJobState.WAITING);
            job.setServiceInstanceId(instanceId);
            job.setServiceOfferingVersionId(versionId);
            job.setRequestedBy(onBehalfOf);
            job.setChangeRequestId(changeRequestId);
            job.setCreated(Date.from(clock.instant()));
            job.setNextWindowStart(Date.from(clock.instant().plusSeconds(3600)));
            job.setLastEvaluation("closed");
            gatedJobs.put(job.getId(), job);
            return Optional.of(job);
        }
        startJob(instanceId, versionId, type == GatedJobType.UPDATE ? ServiceOrderType.UPDATE : ServiceOrderType.ROLLBACK,
                onBehalfOf, changeRequestId);
        return Optional.empty();
    }

    /** The window of the instance opens: its waiting job starts (as the gated job runner does). */
    void openWindow(UUID instanceId) {
        closedWindows.remove(instanceId);
        var job = gatedJobs.values().stream()
                .filter(j -> instanceId.equals(j.getServiceInstanceId()) && j.getState() == GatedJobState.WAITING)
                .findFirst().orElseThrow();
        var order = startJob(instanceId, job.getServiceOfferingVersionId(),
                job.getType() == GatedJobType.UPDATE ? ServiceOrderType.UPDATE : ServiceOrderType.ROLLBACK,
                job.getRequestedBy(), job.getChangeRequestId());
        job.setState(GatedJobState.STARTED);
        job.setServiceOrderId(order.getId());
    }

    /** The waiting job of the instance ends without starting (timeout, cancel by someone, refused start). */
    GatedServiceJob endWaitingJob(UUID instanceId, GatedJobState state) {
        var job = gatedJobs.values().stream()
                .filter(j -> instanceId.equals(j.getServiceInstanceId()) && j.getState() == GatedJobState.WAITING)
                .findFirst().orElseThrow();
        job.setState(state);
        if (state == GatedJobState.CANCELLED) {
            job.setCancelledBy("admin-uuid");
        }
        return job;
    }

    private ServiceOrder startJob(UUID instanceId, UUID versionId, ServiceOrderType type, String onBehalfOf, UUID changeRequestId) {
        var order = new ServiceOrder();
        order.setServiceInstanceId(instanceId);
        order.setServiceOfferingVersionId(versionId);
        order.setType(type);
        order.setOnBehalfOf(onBehalfOf);
        order.setChangeRequestId(changeRequestId);
        order.setCreated(Date.from(clock.instant()));
        var version = offering.hasVersionWithId(versionId).orElseThrow();
        order.setContentHash(version.getContentHash());
        var run = new UpdateJobRun("system-uuid", instanceId, order, UUID.randomUUID(), version);
        run.setAnsibleJobId(UUID.randomUUID());
        runs.put(run.getKey(), run);
        return order;
    }

    /** Ends the job of the instance like the job event handler: run leaves the registry, order is saved. */
    void finishJob(UUID instanceId, ServiceOrderResult result) {
        var run = (UpdateJobRun) runs.remove(ServiceJobRun.key(ServiceJobRun.CORRELATION_TYPE_UPDATE, instanceId.toString()));
        var order = run.getServiceOrder();
        order.setServiceOrderResult(result);
        order.setAnsibleJobId(run.getAnsibleJobId());
        orders.put(order.getId(), order);
    }

    ServiceRolloutRequest request(ServiceRolloutMode mode, UUID targetVersion) {
        var request = new ServiceRolloutRequest();
        request.setServiceOfferingId(offering.getId());
        request.setMode(mode);
        request.setTargetServiceOfferingVersionId(targetVersion);
        return request;
    }

    /** Creates an update rollout to v2 of all instances (as the creator) and returns it. */
    ServiceRollout createUpdate(int maxParallel, int maxFailures) {
        var request = request(ServiceRolloutMode.UPDATE_TO_VERSION, v2.getId());
        request.setMaxParallel(maxParallel);
        request.setMaxFailures(maxFailures);
        return handler.create(request, jwt(CREATOR, false));
    }

    ServiceRollout rollout(UUID id) {
        return rollouts.get(id);
    }

    JwtAuthenticationToken jwt(String subject, boolean admin) {
        return jwt(subject, Duration.ofHours(1), admin ? List.of(KeycloakTokenUtil.ROLE_SLM_ADMIN) : List.of());
    }

    /** Token of an agent (realm role slm-agent). */
    JwtAuthenticationToken agentJwt(String subject) {
        return jwt(subject, Duration.ofHours(1), List.of(ServiceRolloutPlanner.ROLE_SLM_AGENT));
    }

    JwtAuthenticationToken jwt(String subject, Duration validity, List<String> roles) {
        var jwt = Jwt.withTokenValue("token-" + subject).header("alg", "none").subject(subject)
                .issuedAt(clock.instant()).expiresAt(clock.instant().plus(validity)).build();
        var authorities = roles.stream().map(SimpleGrantedAuthority::new).toList();
        return new JwtAuthenticationToken(jwt, authorities, subject);
    }

    /**
     * The change request service as the rollouts see it: create resolves the target with the action handler and fixes
     * the content hash; approve checks it again and executes; reject / withdraw publish the event to the handler.
     */
    class FakeChangeRequests implements ChangeRequestProposals, ChangeRequestCompletion, ChangeRequestExecutions,
            ChangeRequestQueries {

        boolean autoApprove = true;

        final Map<UUID, ChangeRequest> requests = new LinkedHashMap<>();
        final Map<UUID, ResolvedTarget> targets = new HashMap<>();
        final List<String> completions = new CopyOnWriteArrayList<>();
        /** The saved state of the rollout when its change request was completed. */
        final Map<UUID, org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState>
                savedStateAtCompletion = new HashMap<>();

        @Override
        public ChangeRequest propose(ChangeRequestCreateRequest request, Authentication requester) {
            var target = actionHandler.resolve(request, requester);
            var id = UUID.randomUUID();
            var agent = planner.isAgent(requester);
            var requesterSubject = ((JwtAuthenticationToken) requester).getToken().getSubject();
            var cr = changeRequest(id, request, target, ChangeRequestState.SUBMITTED, null,
                    new Requester(requesterSubject, requesterSubject, agent ? RequesterType.AGENT : RequesterType.HUMAN),
                    null, null);
            targets.put(id, target);
            requests.put(id, with(cr, ChangeRequestState.SUBMITTED, actionHandler.contentHash(cr), null));
            // a rollback that names its targets stands for one the rule of the change management exempts (the rule
            // itself is tested with the change request service)
            if (autoApprove || !actionHandler.rollbackTargets(cr).isEmpty()) {
                return approve(id, requesterSubject);
            }
            return requests.get(id);
        }

        ChangeRequest approve(UUID id, String onBehalfOf) {
            var cr = requests.get(id);
            var hash = actionHandler.contentHash(cr);
            if (cr.contentHash() == null || !cr.contentHash().equals(hash)) {
                return fail(id, "content changed");
            }
            cr = with(cr, ChangeRequestState.EXECUTING, cr.contentHash(), onBehalfOf);
            requests.put(id, cr);
            try {
                actionHandler.execute(cr, system);
            } catch (RuntimeException e) {
                return fail(id, e.getMessage());
            }
            return requests.get(id);
        }

        /** The executing change request fails by itself (e.g. its approval expired or was revoked, see executionOf). */
        ChangeRequest failWhileExecuting(UUID id) {
            return end(id, ChangeRequestState.FAILED, ChangeRequestEventType.FAILED);
        }

        /** Ends the change request without an event (the rollout only notices that it no longer executes). */
        void endWithoutEvent(UUID id, ChangeRequestState state) {
            var cr = requests.get(id);
            requests.put(id, with(cr, state, cr.contentHash(), cr.executedOnBehalfOf()));
        }

        ChangeRequest reject(UUID id) {
            return end(id, ChangeRequestState.REJECTED, ChangeRequestEventType.REJECTED);
        }

        private ChangeRequest fail(UUID id, String detail) {
            return end(id, ChangeRequestState.FAILED, ChangeRequestEventType.FAILED);
        }

        private ChangeRequest end(UUID id, ChangeRequestState state, ChangeRequestEventType type) {
            var cr = with(requests.get(id), state, requests.get(id).contentHash(), requests.get(id).executedOnBehalfOf());
            requests.put(id, cr);
            actionHandler.onChangeRequestEvent(new ChangeRequestEvent(id, type, state, cr.title(), 1,
                    RequesterType.HUMAN, null, null, clock.instant()));
            return cr;
        }

        @Override
        public ChangeRequest withdraw(UUID changeRequestId, Authentication caller) {
            return end(changeRequestId, ChangeRequestState.WITHDRAWN, ChangeRequestEventType.WITHDRAWN);
        }

        @Override
        public void complete(UUID changeRequestId, boolean succeeded, String detail) {
            completions.add(changeRequestId + ":" + succeeded + ":" + detail);
            var cr = requests.get(changeRequestId);
            savedStateAtCompletion.put(changeRequestId, savedStates.get(UUID.fromString(cr.targetRef())));
            if (cr.state() != ChangeRequestState.EXECUTING) {
                return;   // as the change request service: completion of an ended change request is ignored
            }
            // as the change request service: the event is delivered synchronously, inside complete
            end(changeRequestId, succeeded ? ChangeRequestState.SUCCEEDED : ChangeRequestState.FAILED,
                    succeeded ? ChangeRequestEventType.SUCCEEDED : ChangeRequestEventType.FAILED);
        }

        @Override
        public Optional<ChangeRequestExecutionScope.Execution> executionOf(UUID changeRequestId) {
            var cr = requests.get(changeRequestId);
            if (cr == null || cr.state() != ChangeRequestState.EXECUTING) {
                return Optional.empty();
            }
            return Optional.of(new ChangeRequestExecutionScope.Execution(cr.id(), cr.type(),
                    new HashSet<>(cr.affectedResourceIds()), new HashSet<>(cr.affectedServiceInstanceIds()),
                    cr.executedOnBehalfOf()));
        }

        ChangeRequest only() {
            assert requests.size() == 1;
            return requests.values().iterator().next();
        }

        @Override
        public Optional<ChangeRequest> findById(UUID changeRequestId) {
            return Optional.ofNullable(requests.get(changeRequestId));
        }

        @Override
        public List<ChangeRequest> findByTarget(UUID targetId, Set<ChangeRequestState> states, Instant createdSince) {
            return List.of();
        }

        @Override
        public long countByTargetAndApproverTypeSince(UUID targetId,
                org.eclipse.slm.service_management.features.change_requests.api.ApproverType approverType, Instant since) {
            return 0;
        }

        @Override
        public List<ChangeRequest> findDecidedSince(Instant since) {
            return List.of();
        }

        @Override
        public List<ChangeRequest> findPendingReviewsByTarget(UUID targetId) {
            return List.of();
        }

        @Override
        public Optional<ChangeRequest> findByJobId(String jobId) {
            return Optional.empty();
        }

        @Override
        public Optional<org.eclipse.slm.service_management.features.change_requests.api.RiskClass> findRiskClass(int level) {
            return Optional.empty();
        }

        @Override
        public List<ChangeRequest> findPendingReviewsDueBefore(Instant dueBefore) {
            return List.of();
        }

        private ChangeRequest with(ChangeRequest c, ChangeRequestState state, String contentHash, String onBehalfOf) {
            return new ChangeRequest(c.id(), c.title(), c.description(), c.type(), c.action(), state,
                    c.targetResourceId(), c.targetServiceInstanceId(), c.targetRef(), c.affectedResourceIds(),
                    c.affectedServiceInstanceIds(), c.deploymentCapabilityServiceId(), c.serviceOfferingId(),
                    c.fromVersionId(), c.toVersionId(), c.serviceOptionValues(), c.riskClass(), c.requiredApprovals(),
                    c.requester(), c.requestedVia(), c.trigger(), c.model(), c.diffRef(), c.diffText(), c.changes(),
                    c.evidence(), c.approvals(), c.escalationReasons(), c.jobIds(), c.executionDetail(), contentHash,
                    c.approvalExpiresAt(), onBehalfOf, c.reviewStatus(), c.reviewDueAt(), c.archived(),
                    c.createdAt(), c.submittedAt(), c.decidedAt(), c.finishedAt(), c.log());
        }

        private ChangeRequest changeRequest(UUID id, ChangeRequestCreateRequest request, ResolvedTarget target,
                                            ChangeRequestState state, String contentHash, Requester requester,
                                            String onBehalfOf, String detail) {
            return new ChangeRequest(id, request.title(), request.description(), ChangeRequestType.STANDARD,
                    ChangeRequestAction.ROLLOUT, state, target.targetResourceId(), target.targetServiceInstanceId(),
                    target.targetRef(), target.affectedResourceIds(), target.affectedServiceInstanceIds(), null,
                    target.serviceOfferingId(), target.fromVersionId(), target.toVersionId(), List.of(), 1, 1,
                    requester, null, null, null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(),
                    detail, contentHash, null, onBehalfOf, null, null, false, clock.instant(), clock.instant(), null,
                    null, List.of());
        }
    }

    static class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
