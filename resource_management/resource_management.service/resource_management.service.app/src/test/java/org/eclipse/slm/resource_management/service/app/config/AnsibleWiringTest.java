package org.eclipse.slm.resource_management.service.app.config;

import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.common.target_runtime.ImageSelector;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.service.client.AnsibleServiceClientFactory;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventDispatcher;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventListener;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterCreateFunctions;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterDeleteFunctions;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterGetFunctions;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterHandler;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterJobEventHandler;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterJobRegistry;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterScaleFunctions;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobEventHandler;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobExecutorListener;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobJpaRepository;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobSchedulingConfig;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.profiler.ProfilerJpaRepository;
import org.eclipse.slm.resource_management.features.profiler.ProfilerService;
import org.eclipse.slm.resource_management.features.profiler.jobs.ProfilerJobEventHandler;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsLookupsFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wiring of the resource management's ansible_service integration: the ansible client beans, the cluster and capability
 * job handling and the app's {@link AnsibleServiceConfig} in one Spring context, with all other collaborators (Keycloak,
 * Consul, Vault, JPA, RabbitMQ) mocked. The ansible_service is a local fake HTTP server; no Docker is needed.
 */
@SpringJUnitConfig(AnsibleWiringTest.Config.class)
@TestPropertySource(properties = {"spring.application.name=resource_management"})
class AnsibleWiringTest {

    private static final UUID ANSIBLE_JOB_ID = UUID.randomUUID();

    private static final List<RecordedRequest> REQUESTS = new CopyOnWriteArrayList<>();

    private static HttpServer fakeAnsibleService;

    private record RecordedRequest(String method, String path, String authorization, String serviceAuthorization,
                                   String body) {
    }

    @Configuration
    @Import({AnsibleServiceConfig.class, AnsibleServiceClientFactory.class, AnsibleJobSubmitter.class,
            AnsibleJobEventDispatcher.class, AnsibleJobEventListener.class,
            ClusterJobRegistry.class, ClusterCreateFunctions.class, ClusterScaleFunctions.class,
            ClusterDeleteFunctions.class, ClusterGetFunctions.class, ClusterHandler.class, ClusterJobEventHandler.class,
            CapabilityJobEventHandler.class, CapabilityJobSchedulingConfig.class, ProfilerService.class,
            ProfilerJobEventHandler.class})
    static class Config {

        @Bean
        FeignHttpMessageConverters feignHttpMessageConverters() {
            // Jackson 3 writes dates as ISO-8601 strings by default
            List<HttpMessageConverter<?>> converters = List.of(new JacksonJsonHttpMessageConverter());
            var feignConverters = mock(FeignHttpMessageConverters.class);
            when(feignConverters.getConverters()).thenReturn(converters);
            return feignConverters;
        }

        /** The job event listener needs a connection factory; RabbitMQ itself is not part of this test. */
        @Bean
        ConnectionFactory connectionFactory() {
            return mock(ConnectionFactory.class, Answers.RETURNS_DEEP_STUBS);
        }

        @Bean
        RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
            var rabbitTemplate = mock(RabbitTemplate.class);
            when(rabbitTemplate.getConnectionFactory()).thenReturn(connectionFactory);
            return rabbitTemplate;
        }
    }

    @MockitoBean
    KeycloakServiceClient keycloakServiceClient;
    @MockitoBean
    KeycloakAdminClient keycloakAdminClient;
    @MockitoBean
    LoadBalancerClient loadBalancerClient;
    @MockitoBean
    NotificationMessageSender notificationMessageSender;
    @MockitoBean
    MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;
    @MockitoBean
    ClusterCapabilityServicePersistence clusterCapabilityServicePersistence;
    @MockitoBean
    ResourceJpaRepository resourceJpaRepository;
    @MockitoBean
    CapabilityJpaRepository capabilityJpaRepository;
    @MockitoBean
    AccessControlService accessControlService;
    @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
    VaultClientFactory vaultClientFactory;
    @MockitoBean
    RemoteAccessManager remoteAccessManager;
    @MockitoBean
    CapabilityJobJpaRepository capabilityJobJpaRepository;
    @MockitoBean
    CapabilityJobExecutorListener capabilityJobExecutorListener;
    @MockitoBean
    DeviceCapabilityServicePersistence deviceCapabilityServicePersistence;
    @MockitoBean
    ProfilerJpaRepository profilerJpaRepository;
    @MockitoBean
    ExecutionTargetsLookupsFactory executionTargetsLookupsFactory;
    @MockitoBean
    ResourcesSubmodelManager resourcesSubmodelManager;
    @MockitoBean
    TargetRuntimeService targetRuntimeService;

    @Autowired
    ApplicationContext context;
    @Autowired
    AnsibleJobSubmitter submitter;
    @Autowired
    AnsibleJobEventDispatcher dispatcher;
    @Autowired
    AnsibleJobEventListener listener;
    @Autowired
    ClusterJobRegistry clusterJobRegistry;
    @Autowired
    ClusterDeleteFunctions clusterDeleteFunctions;

    @BeforeAll
    static void startFakeAnsibleService() throws Exception {
        fakeAnsibleService = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeAnsibleService.createContext("/", exchange -> {
            var headers = exchange.getRequestHeaders();
            REQUESTS.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    headers.getFirst("Authorization"), headers.getFirst("X-Slm-Service-Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            var response = ("{\"id\":\"" + ANSIBLE_JOB_ID + "\",\"status\":\"PENDING\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        fakeAnsibleService.start();
    }

    @AfterAll
    static void stopFakeAnsibleService() {
        fakeAnsibleService.stop(0);
    }

    @BeforeEach
    void clearRequests() {
        REQUESTS.clear();
        // no target runtimes known: actions without image variants run with their own image
        when(targetRuntimeService.select(any(), any(), any())).thenAnswer(invocation -> ImageSelector.select(
                invocation.getArgument(0), invocation.getArgument(1), List.of(), List.of()));
        when(targetRuntimeService.selectOrProbe(any(), any(), any(), any())).thenAnswer(invocation -> ImageSelector.select(
                invocation.getArgument(0), invocation.getArgument(1), List.of(), List.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitterGetsTheServiceAccountTokenSuppliersOfTheApp() {
        var supplier = (Function<String, Supplier<String>>) ReflectionTestUtils.getField(submitter,
                "serviceAccountTokenSupplierForIssuer");

        assertThat(supplier).isSameAs(context.getBean("serviceAccountTokenSuppliers"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dispatcherRoutesEachCorrelationTypeToItsHandler() {
        // a correlation type claimed by two handlers would already fail the context start
        var handlers = (Map<String, AnsibleJobEventHandler>) ReflectionTestUtils.getField(dispatcher,
                "handlersByCorrelationType");

        assertThat(handlers).containsOnlyKeys("CLUSTER_CREATE", "CLUSTER_SCALE", "CLUSTER_DELETE",
                "CAPABILITY_INSTALL", "CAPABILITY_UNINSTALL", "PROFILER_RUN");
        assertThat(handlers.get("CLUSTER_CREATE")).isInstanceOf(ClusterJobEventHandler.class);
        assertThat(handlers.get("CLUSTER_SCALE")).isInstanceOf(ClusterJobEventHandler.class);
        assertThat(handlers.get("CLUSTER_DELETE")).isInstanceOf(ClusterJobEventHandler.class);
        assertThat(handlers.get("CAPABILITY_INSTALL")).isInstanceOf(CapabilityJobEventHandler.class);
        assertThat(handlers.get("CAPABILITY_UNINSTALL")).isInstanceOf(CapabilityJobEventHandler.class);
        assertThat(handlers.get("PROFILER_RUN")).isInstanceOf(ProfilerJobEventHandler.class);
    }

    @Test
    void staleClusterOperationsAreFailedOnSchedule() {
        var tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .flatMap(holder -> holder.getScheduledTasks().stream())
                .map(Object::toString)
                .toList();

        assertThat(tasks).anyMatch(task -> task.endsWith("ClusterJobEventHandler.failStaleOperations"));
    }

    @Test
    void clusterDeleteSubmitsTheJobWithBothTokensAndIsCompletedByItsJobEvent() throws Exception {
        when(keycloakServiceClient.knowsIssuer(TENANT_ISSUER)).thenReturn(true);
        when(keycloakServiceClient.getJwtAuthentication(TENANT_ISSUER)).thenReturn(jwt("svc-token", "service-account"));
        when(loadBalancerClient.choose("ansible-service")).thenReturn(new DefaultServiceInstance("ansible-service-1",
                "ansible-service", "127.0.0.1", fakeAnsibleService.getAddress().getPort(), false,
                Map.of("contextPath", "/ansible-service")));
        var cluster = cluster();

        var clusterJob = clusterDeleteFunctions.createClusterJob(jwt(USER_TOKEN, "user-1"), cluster);

        assertThat(REQUESTS).hasSize(1);
        var request = REQUESTS.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/ansible-service/jobs");
        assertThat(request.authorization()).isEqualTo("Bearer " + USER_TOKEN);
        assertThat(request.serviceAuthorization()).isEqualTo("Bearer svc-token");
        JsonNode body = new ObjectMapper().readTree(request.body());
        assertThat(body.at("/action/repo").asString()).isEqualTo("https://github.com/eclipse-slm/k3s.git");
        assertThat(body.at("/action/ref").asString()).isEqualTo("main");
        assertThat(body.at("/action/playbook").asString()).isEqualTo("uninstall.yml");
        assertThat(body.at("/action/timeoutMinutes").asInt()).isEqualTo(15);
        assertThat(body.at("/correlation/type").asString()).isEqualTo("CLUSTER_DELETE");
        assertThat(body.at("/correlation/id").asString()).isEqualTo(cluster.getServiceId().toString());
        assertThat(body.at("/vars/supported_connection_types").toString()).isEqualTo("[\"ssh\"]");
        assertThat(clusterJob.getAnsibleJobId()).isEqualTo(ANSIBLE_JOB_ID);
        assertThat(clusterJobRegistry.find(clusterJob.getKey())).containsSame(clusterJob);

        listener.onMessage(jobEvent(new AnsibleJobEventMessage(ANSIBLE_JOB_ID, AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation("CLUSTER_DELETE", cluster.getServiceId().toString()), null, null, Map.of())));

        assertThat(clusterJobRegistry.find(clusterJob.getKey())).isEmpty();
        verify(clusterCapabilityServicePersistence).delete(cluster.getServiceId());
        verify(notificationMessageSender).sendMessage(any());
    }

    private static final String TENANT_ISSUER = "https://kc.example/auth/realms/tenant-b";
    /** Unsigned compact JWT: the submitter only reads its issuer to select the service account of the same tenant. */
    private static final String USER_TOKEN = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"none\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "."
            + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("{\"iss\":\"" + TENANT_ISSUER + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".sig";

    private static JwtAuthenticationToken jwt(String tokenValue, String subject) {
        return new JwtAuthenticationToken(Jwt.withTokenValue(tokenValue).header("alg", "none").subject(subject)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build());
    }

    private static ClusterCapabilityService cluster() {
        var capability = new DeploymentCapability();
        capability.setName("K3s");
        capability.getActions().put(ActionType.UNINSTALL, new AnsibleAction("https://github.com/eclipse-slm/k3s.git",
                "main", "uninstall.yml", Set.of(ConnectionType.ssh)));
        var clusterId = UUID.randomUUID();
        return new ClusterCapabilityService(clusterId, clusterId, capability, new HashMap<>(),
                CapabilityServiceStatus.READY, false, Map.of());
    }

    private static Message jobEvent(AnsibleJobEventMessage event) throws Exception {
        var properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setHeader("__TypeId__", AnsibleJobEventMessage.class.getName());
        return new Message(new ObjectMapper().writeValueAsBytes(event), properties);
    }
}
