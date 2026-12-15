package org.eclipse.slm.service_management.features.service_deployment.impl.checks;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.service.client.ProvidersApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckResult;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckSpec;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceCheckRunnerTest {

    private AnsibleJobSubmitter submitter;
    private ServiceJobRegistry registry;
    private ServiceCheckRunner runner;
    private ServiceInstance instance;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        submitter = mock(AnsibleJobSubmitter.class);
        registry = new ServiceJobRegistry(submitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES);
        var factory = mock(ResourceManagementClientFactory.class);
        var client = mock(ResourceManagementClient.class);
        var providers = mock(ProvidersApiClient.class);
        when(factory.createWithBearerTokenAuth(USER_TOKEN)).thenReturn(client);
        when(client.providers()).thenReturn(providers);
        var capabilityServiceId = UUID.randomUUID();
        when(providers.getServiceHosters(any())).thenReturn(
                List.of(serviceHoster(capability("Docker"), UUID.randomUUID(), capabilityServiceId)));
        instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                capabilityServiceId, UUID.randomUUID(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());
        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job(ansibleJobId));
        runner = new ServiceCheckRunner(factory, mock(ServiceInstancePersistence.class), registry);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitsCheckActionWithParametersAndMapsSuccessToPassed() {
        var future = runner.runOnce(jwt(), instance, new CheckSpec(
                org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckMode.ALL_PASSED_DURING_WINDOW,
                Map.of("threshold", 5), 30, 10, null));

        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        verify(submitter).submit(eq(USER_TOKEN), action.capture(), eq(instance.getResourceId()), anyString(),
                vars.capture(), eq(Map.of()), eq(new JobCorrelation("SERVICE_CHECK", instance.getId().toString())));
        assertThat(action.getValue().playbook()).isEqualTo("check.yml");
        assertThat(vars.getValue()).containsEntry("threshold", 5)
                .containsEntry("service_id", instance.getId().toString());
        assertThat(future).isNotDone();

        var run = (CheckJobRun) registry.find("SERVICE_CHECK:" + instance.getId()).orElseThrow();
        runner.onCheckJobFinished(run, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_CHECK, instance.getId()));
        assertThat(future.join()).isEqualTo(CheckResult.PASSED);
    }

    @Test
    void jobOutcomeMapping() {
        assertThat(ServiceCheckRunner.toResult(AnsibleJobStatus.FAILED)).isEqualTo(CheckResult.FAILED);
        assertThat(ServiceCheckRunner.toResult(AnsibleJobStatus.TIMED_OUT)).isEqualTo(CheckResult.ERROR);
        assertThat(ServiceCheckRunner.toResult(AnsibleJobStatus.CANCELED)).isEqualTo(CheckResult.ERROR);
    }

    @Test
    void secondRunWhileRunningIsError() {
        runner.runOnce(jwt(), instance, new CheckSpec());
        assertThat(runner.runOnce(jwt(), instance, new CheckSpec()).join()).isEqualTo(CheckResult.ERROR);
    }
}
