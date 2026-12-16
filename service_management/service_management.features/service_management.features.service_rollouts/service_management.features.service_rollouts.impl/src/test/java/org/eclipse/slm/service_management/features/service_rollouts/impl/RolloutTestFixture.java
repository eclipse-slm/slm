package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceHistoryEntry;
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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Mocked collaborators of the rollout classes: an offering with versions 1.0.0 / 2.0.0, instances on 1.0.0, a fake job
 * registry (an update / rollback call registers an {@link UpdateJobRun}) and an in-memory order repository.
 */
class RolloutTestFixture {

    static final String CREATOR = "creator-uuid";
    static final String OTHER_USER = "other-uuid";
    static final int MAX_PARALLEL = 20;
    static final int MAX_TARGETS = 5;
    static final int AGENT_MAX_TARGETS = 2;
    static final int MAX_PAGE_SIZE = 50;
    static final Duration PAUSED_TOKEN_RETENTION = Duration.ofMinutes(60);

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-15T10:00:00Z"));

    final ServiceInstancesHandler serviceInstancesHandler = mock(ServiceInstancesHandler.class);
    final ServiceOfferingHandler serviceOfferingHandler = mock(ServiceOfferingHandler.class);
    final ServiceRolloutJpaRepository rolloutRepository = mock(ServiceRolloutJpaRepository.class);
    final ServiceJobRegistry serviceJobRegistry = mock(ServiceJobRegistry.class);
    final ServiceOrderJpaRepository orderRepository = mock(ServiceOrderJpaRepository.class);
    final List<ServiceRolloutTargetCheck> checks = new ArrayList<>();

    final Map<String, ServiceJobRun> runs = new ConcurrentHashMap<>();
    final Map<UUID, ServiceOrder> orders = new ConcurrentHashMap<>();
    final Map<UUID, ServiceRollout> rollouts = new LinkedHashMap<>();
    /** Post-deployment verification per service order (default: none). */
    final Map<UUID, ServiceRolloutTargetVerification.Result> verifications = new ConcurrentHashMap<>();

    final ServiceOffering offering = new ServiceOffering(UUID.randomUUID());
    final ServiceOfferingVersion v1;
    final ServiceOfferingVersion v2;
    final List<ServiceInstance> instances = new ArrayList<>();

    final InMemoryServiceRolloutCredentials credentials;
    final ServiceRolloutPlanner planner;
    final ServiceRolloutExecutor executor;
    final ServiceRolloutHandler handler;

    @SuppressWarnings("unchecked")
    RolloutTestFixture(int instanceCount) throws Exception {
        v1 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", new DockerContainerDeploymentDefinition());
        v2 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0", new DockerContainerDeploymentDefinition());
        offering.getVersions().add(v1);
        offering.getVersions().add(v2);
        when(serviceOfferingHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);

        for (int i = 0; i < instanceCount; i++) {
            instances.add(new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                    UUID.randomUUID(), offering.getId(), v1.getId(), new ArrayList<>(), new ArrayList<>()));
        }
        when(serviceInstancesHandler.getServiceInstancesOfUser(any())).thenAnswer(inv -> List.copyOf(instances));
        when(serviceInstancesHandler.getServiceInstanceOfUser(any(), any())).thenAnswer(inv -> instance(inv.getArgument(0)));
        // every instance was deployed with v1 (and never ran on v2)
        when(serviceInstancesHandler.getHistoryOfServiceInstance(any(), any())).thenAnswer(inv -> List.of(
                new ServiceInstanceHistoryEntry(UUID.randomUUID(), new Date(), null, v1.getId(), "1.0.0",
                        ServiceOrderResult.SUCCESSFULL, null, null, null, true, false)));

        doAnswer(inv -> {
            startJob(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(serviceInstancesHandler).updateServiceInstanceToVersion(any(), any(), any(), any());
        doAnswer(inv -> {
            startJob(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(serviceInstancesHandler).rollbackServiceInstance(any(), any(), any(), any());

        when(serviceJobRegistry.find(anyString())).thenAnswer(inv -> Optional.ofNullable(runs.get(inv.<String>getArgument(0))));
        when(orderRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(orders.get(inv.<UUID>getArgument(0))));
        when(orderRepository.findByServiceInstanceId(any())).thenAnswer(inv -> orders.values().stream()
                .filter(o -> inv.getArgument(0).equals(o.getServiceInstanceId())).toList());

        when(rolloutRepository.save(any())).thenAnswer(inv -> {
            ServiceRollout r = inv.getArgument(0);
            rollouts.put(r.getId(), r);
            return r;
        });
        when(rolloutRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(rollouts.get(inv.<UUID>getArgument(0))));
        when(rolloutRepository.findServiceInstanceIdsOfTargets(any(), any())).thenReturn(List.of());

        ObjectProvider<ServiceRolloutTargetCheck> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> checks.stream());

        credentials = new InMemoryServiceRolloutCredentials(Duration.ofSeconds(120), clock);
        planner = new ServiceRolloutPlanner(serviceInstancesHandler, serviceOfferingHandler, rolloutRepository, provider,
                MAX_PARALLEL, MAX_TARGETS, AGENT_MAX_TARGETS);
        executor = new ServiceRolloutExecutor(rolloutRepository, planner, credentials, serviceInstancesHandler,
                serviceOfferingHandler, serviceJobRegistry, orderRepository, PAUSED_TOKEN_RETENTION,
                orderId -> verifications.getOrDefault(orderId,
                        ServiceRolloutTargetVerification.Result.of(ServiceRolloutTargetVerification.Outcome.NONE)),
                clock);
        handler = new ServiceRolloutHandler(rolloutRepository, planner, credentials, serviceInstancesHandler,
                MAX_PAGE_SIZE, clock);
    }

    ServiceInstance instance(UUID id) throws Exception {
        return instances.stream().filter(i -> i.getId().equals(id)).findFirst()
                .orElseThrow(() -> new org.eclipse.slm.service_management.features.service_deployment.api
                        .serviceinstances.ServiceInstanceNotFoundException(id));
    }

    private void startJob(UUID instanceId, UUID versionId) {
        var order = new ServiceOrder();
        order.setServiceInstanceId(instanceId);
        order.setServiceOfferingVersionId(versionId);
        order.setCreated(Date.from(clock.instant()));
        var version = offering.hasVersionWithId(versionId).orElseThrow();
        var run = new UpdateJobRun(CREATOR, instanceId, order, UUID.randomUUID(), version);
        run.setAnsibleJobId(UUID.randomUUID());
        runs.put(run.getKey(), run);
    }

    /** Ends the job of the instance like the job event handler: run leaves the registry, order is saved. */
    void finishJob(UUID instanceId, org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult result) {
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
        return jwt(subject, admin, Duration.ofHours(1));
    }

    JwtAuthenticationToken jwt(String subject, boolean admin, Duration validity) {
        return jwt(subject, validity, admin ? List.of(KeycloakTokenUtil.ROLE_SLM_ADMIN) : List.of());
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
