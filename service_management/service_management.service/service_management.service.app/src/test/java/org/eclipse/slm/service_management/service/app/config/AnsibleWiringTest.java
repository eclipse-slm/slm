package org.eclipse.slm.service_management.service.app.config;

import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.service.client.AnsibleServiceClientFactory;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventDispatcher;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventListener;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobSchedulingConfig;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wiring of the service management's ansible_service integration: the ansible client beans, the service job handling
 * and the app's {@link AnsibleServiceConfig} in one Spring context, with all other collaborators (Keycloak, Consul,
 * JPA, resource management, RabbitMQ) mocked. No Docker is needed.
 */
@SpringJUnitConfig(AnsibleWiringTest.Config.class)
@TestPropertySource(properties = {"spring.application.name=service_management"})
class AnsibleWiringTest {

    @Configuration
    @Import({AnsibleServiceConfig.class, AnsibleServiceClientFactory.class, AnsibleJobSubmitter.class,
            AnsibleJobEventDispatcher.class, AnsibleJobEventListener.class,
            ServiceJobRegistry.class, ServiceJobSchedulingConfig.class, ServiceJobEventHandler.class,
            ServiceDeploymentHandler.class, ServiceUpdateHandler.class, ServiceUndeploymentHandler.class,
            org.eclipse.slm.service_management.features.service_deployment.impl.checks.ServiceCheckRunner.class})
    static class Config {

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
    org.eclipse.slm.common.keycloak.config.jwt.JwtAuthenticationConverter jwtAuthenticationConverter;
    @MockitoBean
    LoadBalancerClient loadBalancerClient;
    @MockitoBean
    MinioClient minioClient;
    @MockitoBean
    KeycloakAdminClient keycloakAdminClient;
    @MockitoBean
    ResourceManagementClientFactory resourceManagementClientFactory;
    @MockitoBean
    ServiceOrderJpaRepository serviceOrderJpaRepository;
    @MockitoBean
    ServiceInstancePersistence serviceInstancePersistence;
    @MockitoBean
    ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;
    @MockitoBean
    ServiceOfferingVersionHandler serviceOfferingVersionHandler;
    @MockitoBean
    ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer;
    @MockitoBean
    org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ServiceOperationRecorder serviceOperationRecorder;

    @Autowired
    ApplicationContext context;
    @Autowired
    ConnectionFactory connectionFactory;
    @Autowired
    AnsibleJobSubmitter submitter;
    @Autowired
    AnsibleJobEventDispatcher dispatcher;
    @Autowired
    AnsibleJobEventListener listener;

    @Test
    @SuppressWarnings("unchecked")
    void submitterGetsTheServiceAccountTokenSuppliersOfTheApp() {
        var supplier = (Function<String, Supplier<String>>) ReflectionTestUtils.getField(submitter,
                "serviceAccountTokenSupplierForIssuer");

        assertThat(supplier).isSameAs(context.getBean("serviceAccountTokenSuppliers"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dispatcherRoutesEachCorrelationTypeToTheServiceJobEventHandler() {
        // a correlation type claimed by two handlers would already fail the context start
        var handlers = (Map<String, AnsibleJobEventHandler>) ReflectionTestUtils.getField(dispatcher,
                "handlersByCorrelationType");

        assertThat(handlers).containsOnlyKeys("SERVICE_DEPLOY", "SERVICE_UPDATE", "SERVICE_UNDEPLOY", "SERVICE_CHECK");
        assertThat(handlers.values()).allSatisfy(handler -> assertThat(handler).isInstanceOf(ServiceJobEventHandler.class));
    }

    @Test
    void staleServiceJobCleanupIsScheduled() {
        var tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .flatMap(holder -> holder.getScheduledTasks().stream())
                .map(Object::toString)
                .toList();

        assertThat(tasks).anyMatch(task -> task.endsWith("ServiceJobRegistry.removeStaleJobs"));
    }

    /**
     * Documents that RabbitMQ is needed at startup: the job event listener declares the ansible exchange and its queue
     * while the context starts ({@code @PostConstruct}), i.e. it opens a broker connection. Here the connection factory
     * is a mock, so the context boots; with a real connection factory and no reachable broker the start fails with a
     * connection error (see the comments next to the properties in application.yml).
     */
    @Test
    void jobEventListenerConnectsToTheBrokerDuringStartup() {
        assertThat(listener).isNotNull();
        verify(connectionFactory, atLeastOnce()).createConnection();
    }
}
