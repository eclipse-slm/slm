package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceEntity;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServicePersistenceMapper;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHosterHandler;
import org.eclipse.slm.resource_management.features.device_capabilities.DeviceCapabilitiesVaultClient;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging.CapabilityJobEventMessage;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging.CapabilityJobEventMessageSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Where the install parameters of a capability end up: parameters marked as secret only in Vault, the others in the
 * database, the API, the events and the service meta of the jobs. Uses the real persistence (MariaDB testcontainer).
 */
@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = CapabilityJobParametersJpaTest.Config.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CapabilityJobParametersJpaTest {

    @EntityScan(basePackageClasses = {CapabilityJob.class, CapabilityServiceEntity.class, DeploymentCapability.class})
    @EnableJpaRepositories(basePackageClasses = {CapabilityJobJpaRepository.class, CapabilityServiceJpaRepository.class})
    static class Config {
    }

    private static final String SECRET = "invented-Secret-4711";
    private static final String NON_SECRET = "invented-user";

    @Autowired
    private CapabilityJobJpaRepository jobRepository;
    @Autowired
    private CapabilityServiceJpaRepository serviceRepository;
    @Autowired
    private CapabilityJpaRepository capabilityRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final UUID resourceId = UUID.randomUUID();
    private RabbitTemplate rabbitTemplate;
    private DeviceCapabilitiesVaultClient vaultClient;
    private CapabilityServiceQueryService queryService;
    private CapabilityJobServiceImpl service;

    @BeforeEach
    void installCapability() throws Exception {
        var capability = capabilityRepository.save(CapabilityJobTestData.capability());
        var mapper = new CapabilityServicePersistenceMapper(capabilityRepository);
        var accessControl = mock(AccessControlService.class);
        var persistence = new DeviceCapabilityServicePersistence(serviceRepository, capabilityRepository, mapper,
                accessControl, mock(ApplicationEventPublisher.class));
        queryService = new CapabilityServiceQueryService(serviceRepository, mapper);
        rabbitTemplate = mock(RabbitTemplate.class, RETURNS_DEEP_STUBS);
        vaultClient = mock(DeviceCapabilitiesVaultClient.class);
        when(vaultClient.getVaultGroupId(anyString())).thenReturn(UUID.randomUUID().toString());
        var submitter = mock(AnsibleJobSubmitter.class);
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(
                new AnsibleJobDTO(UUID.randomUUID(), "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null,
                        null, null, null, null, null, null, null, null, null));
        var resourcesManager = mock(ResourcesManager.class);
        when(resourcesManager.getResourceByIdOrThrow(eq(resourceId), any(UserContext.class)))
                .thenReturn(new BasicResource(resourceId, "host", "10.0.0.1"));
        var capabilitiesManager = mock(CapabilitiesManager.class);
        when(capabilitiesManager.getCapabilityByIdOrThrow(capability.getId())).thenReturn(capability);
        var interceptor = new CapabilityJobStateMachineInterceptor(jobRepository,
                new CapabilityJobEventMessageSender(rabbitTemplate, accessControl));
        service = new CapabilityJobServiceImpl(resourcesManager, capabilitiesManager,
                new CapabilityJobExecutorFactory(submitter, persistence, 15), jobRepository,
                new CapabilityJobStateMachineFactory(interceptor), persistence, vaultClient, 15, 90, new MutableClock());

        service.initCapabilityJob(CapabilityJobTestData.jwt(), resourceId, capability.getId(), false,
                new HashMap<>(Map.of("username", NON_SECRET, "password", SECRET)), false, "/users/u");
    }

    @AfterEach
    void cleanUp() {
        jobRepository.deleteAll();
        serviceRepository.deleteAll();
        capabilityRepository.deleteAll();
    }

    private static void assertOnlyNonSecret(String content) {
        assertThat(content).contains(NON_SECRET).doesNotContain(SECRET);
    }

    @Test
    void vaultGetsTheSecret() {
        assertThat(mockingDetails(vaultClient).getInvocations())
                .filteredOn(i -> i.getMethod().getName().equals("addDeviceCapabilityServiceSecrets"))
                .singleElement().satisfies(i -> assertThat(i.getArguments()[1].toString()).contains(SECRET));
    }

    @Test
    void capabilityJobTableHasNoSecret() {
        assertOnlyNonSecret(jdbc.queryForList("SELECT * FROM capability_job").toString());
    }

    @Test
    void capabilityServiceTableHasNoSecret() {
        assertOnlyNonSecret(jdbc.queryForList("SELECT * FROM capability_service_entity").toString());
    }

    @Test
    void capabilityJobsApiReturnsNoSecret() {
        assertOnlyNonSecret(json.writeValueAsString(
                CapabilityJobMapper.INSTANCE.toDtoList(service.getCapabilityJobsOfResource(resourceId))));
    }

    @Test
    void serviceHostersApiReturnsNoSecret() {
        assertOnlyNonSecret(json.writeValueAsString(
                new ServiceHosterHandler(queryService).getServiceHosters(Optional.empty())));
    }

    @Test
    void capabilityJobEventsHaveNoSecret() {
        var messages = mockingDetails(rabbitTemplate).getInvocations().stream()
                .flatMap(i -> Arrays.stream(i.getArguments()))
                .filter(CapabilityJobEventMessage.class::isInstance).toList();
        assertThat(messages).isNotEmpty();
        assertOnlyNonSecret(json.writeValueAsString(messages));
    }

    /** The service meta is what a job gets as {@code slm.service_meta} (execution targets). */
    @Test
    void serviceMetaOfJobsHasNoSecret() {
        assertOnlyNonSecret(queryService.getCapabilityServicesOfResource(resourceId).get(0).getMeta().toString());
    }
}
