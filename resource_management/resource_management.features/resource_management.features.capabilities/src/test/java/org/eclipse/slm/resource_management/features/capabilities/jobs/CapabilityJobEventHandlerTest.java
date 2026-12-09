package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.SingleHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilityServicePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CapabilityJobEventHandlerTest {

    private static final String INSTALL = "CAPABILITY_INSTALL";
    private static final String UNINSTALL = "CAPABILITY_UNINSTALL";

    private CapabilityJobJpaRepository repository;
    private CapabilityJobExecutorListener listener;
    private SingleHostCapabilityServicePersistence persistence;
    private CapabilityJobEventHandler handler;

    private UUID resourceId;
    private SingleHostCapabilityService capabilityService;
    private CapabilityJob job;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        repository = mock(CapabilityJobJpaRepository.class);
        listener = mock(CapabilityJobExecutorListener.class);
        persistence = mock(SingleHostCapabilityServicePersistence.class);
        handler = new CapabilityJobEventHandler(repository, listener, persistence);

        var capability = CapabilityJobTestData.capability();
        resourceId = UUID.randomUUID();
        capabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, false);
        job = CapabilityJobTestData.job(resourceId, capability.getId(), CapabilityJobState.INSTALLING);
        ansibleJobId = UUID.randomUUID();
        job.setAnsibleJobId(ansibleJobId);
        when(repository.findById(job.getId())).thenReturn(Optional.of(job));
        when(persistence.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId)).thenReturn(capabilityService);
    }

    private AnsibleJobEventMessage event(AnsibleJobStatus status, Map<String, Object> artifactData) {
        var type = job.getState() == CapabilityJobState.UNINSTALLING ? UNINSTALL : INSTALL;
        return event(type, status, artifactData);
    }

    private AnsibleJobEventMessage event(String type, AnsibleJobStatus status, Map<String, Object> artifactData) {
        return new AnsibleJobEventMessage(ansibleJobId, status, new JobCorrelation(type, job.getId().toString()),
                status == AnsibleJobStatus.SUCCESSFUL ? null : AnsibleJobErrorCode.PLAYBOOK_FAILED,
                status == AnsibleJobStatus.SUCCESSFUL ? null : "Task 'install' failed", artifactData);
    }

    private String errorMessage() {
        var error = ArgumentCaptor.forClass(Exception.class);
        verify(listener).onError(eq(job), any(), error.capture());
        return error.getValue().getMessage();
    }

    @Test
    void handlesInstallAndUninstallCorrelationTypes() {
        assertThat(handler.correlationTypes()).containsExactlyInAnyOrder(INSTALL, UNINSTALL);
    }

    @Test
    void installingAndSuccessfulCompletesInstall() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));

        verify(listener).onCapabilityInstalled(job, capabilityService);
        verify(listener, never()).onError(any(), any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void installingAndSuccessfulAppliesServiceMetaBeforeCompletingAndIgnoresOtherKeys() {
        var artifactData = new HashMap<String, Object>();
        artifactData.put("service_meta", Map.of("url", "http://host:9000"));
        artifactData.put("service_secrets", Map.of("admin_password", "pw"));
        artifactData.put("other", List.of(1, 2));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, artifactData));

        var order = org.mockito.Mockito.inOrder(persistence, listener);
        order.verify(persistence).updateCapabilityService(argThat(service ->
                ((SingleHostCapabilityService) service).getCustomMeta().equals(Map.of("url", "http://host:9000"))));
        order.verify(listener).onCapabilityInstalled(job, capabilityService);
        verify(listener, never()).onError(any(), any(), any());
    }

    @Test
    void serviceSecretsAreIgnoredEvenIfInvalid() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_secrets", "not-a-map")));

        verify(listener).onCapabilityInstalled(job, capabilityService);
        verify(listener, never()).onError(any(), any(), any());
    }

    @Test
    void maskedServiceMetaValueIsAnError() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta",
                Map.of("url", "http://host:9000", "token", "Bearer ********"))));

        assertThat(errorMessage()).contains("service_meta").contains("token").doesNotContain("Bearer");
        verify(listener, never()).onCapabilityInstalled(any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void invalidServiceMetaTypeIsAnError() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta", "not-a-map")));

        assertThat(errorMessage()).contains("service_meta");
        verify(listener, never()).onCapabilityInstalled(any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void numberAndBooleanServiceMetaValuesAreStoredAsStrings() {
        // ansible-core >= 2.19 renders "{{ port }}" as a number when the variable is one
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta",
                Map.of("node_exporter_port", 9100, "tls", true))));

        verify(persistence).updateCapabilityService(argThat(service ->
                ((SingleHostCapabilityService) service).getCustomMeta().equals(Map.of("node_exporter_port", "9100", "tls", "true"))));
        verify(listener).onCapabilityInstalled(eq(job), any());
        verify(listener, never()).onError(any(), any(), any());
    }

    @Test
    void invalidServiceMetaValueTypeIsAnError() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta", Map.of("port", Map.of("nested", 1)))));

        assertThat(errorMessage()).contains("service_meta");
        verify(listener, never()).onCapabilityInstalled(any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void failureWhileApplyingArtifactDataIsAnError() {
        org.mockito.Mockito.doThrow(new IllegalStateException("X-Consul-Token: secret"))
                .when(persistence).updateCapabilityService(any());

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta", Map.of("a", "b"))));

        assertThat(errorMessage()).contains("IllegalStateException").doesNotContain("secret");
        verify(listener, never()).onCapabilityInstalled(any(), any());
    }

    @Test
    void uninstallingAndSuccessfulCompletesUninstall() {
        job.setState(CapabilityJobState.UNINSTALLING);

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta", Map.of("a", "b"))));

        verify(listener).onCapabilityUninstalled(eq(job), any());
        verify(listener, never()).onError(any(), any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    private static Map<String, Object> slmServices(String service, String interfaceId, Object port) {
        var itf = new HashMap<String, Object>();
        itf.put("id", interfaceId);
        itf.put("protocol", "http");
        itf.put("port", port);
        itf.put("path", "/metrics");
        itf.put("purposes", List.of("prometheus-metrics"));
        return Map.of("version", 1, "services", List.of(Map.of("name", service, "interfaces", List.of(itf))));
    }

    @Test
    void installStoresTheReportedServicesWithTheCapabilityService() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("slm_services", slmServices("node_exporter", "metrics", 9100))));

        var order = org.mockito.Mockito.inOrder(persistence, listener);
        order.verify(persistence).updateCapabilityService(argThat(service -> {
            var provided = ((SingleHostCapabilityService) service).getProvidedServices();
            return provided != null && provided.services().get(0).interfaces().get(0).port() == 9100;
        }));
        order.verify(listener).onCapabilityInstalled(eq(job), any());
        verify(listener, never()).onError(any(), any(), any());
    }

    @Test
    void invalidReportedServicesFailTheInstall() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("slm_services", slmServices("node_exporter", "metrics", 70000))));

        assertThat(errorMessage()).contains("slm_services").contains("services[0].interfaces[0].port");
        verify(listener, never()).onCapabilityInstalled(any(), any());
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void anInterfaceOfAnotherCapabilityOfTheResourceFailsTheInstall() throws Exception {
        var other = CapabilityJobTestData.capabilityService(CapabilityJobTestData.capability(), resourceId, false);
        other.setProvidedServices(CapabilityJobEventHandler.providedServices(
                Map.of("slm_services", slmServices("node_exporter", "metrics", 9100))));
        when(persistence.getSingleHostCapabilityServicesOfResource(resourceId)).thenReturn(List.of(other, capabilityService));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("slm_services", slmServices("node_exporter", "metrics", 9101))));

        assertThat(errorMessage()).contains("already reported by another capability");
        verify(persistence, never()).updateCapabilityService(any());
    }

    @Test
    void nodeExporterPortHasNoSpecialMeaningAnymore() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, Map.of("service_meta", Map.of("node_exporter_port", "9100"))));

        verify(persistence).updateCapabilityService(argThat(service ->
                ((SingleHostCapabilityService) service).getProvidedServices() == null));
        verify(listener).onCapabilityInstalled(eq(job), any());
    }


    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"FAILED", "CANCELED", "TIMED_OUT"})
    void installingAndOtherFinalStatusIsAnError(AnsibleJobStatus status) {
        handler.handle(event(status, null));

        assertThat(errorMessage()).contains(status.name()).contains("PLAYBOOK_FAILED").contains("Task 'install' failed");
        verify(listener, never()).onCapabilityInstalled(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"FAILED", "CANCELED", "TIMED_OUT"})
    void uninstallingAndOtherFinalStatusIsAnError(AnsibleJobStatus status) {
        job.setState(CapabilityJobState.UNINSTALLING);

        handler.handle(event(status, null));

        assertThat(errorMessage()).contains(status.name());
        verify(listener, never()).onCapabilityUninstalled(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"PENDING", "PREPARING", "RUNNING"})
    void nonFinalEventsAreIgnored(AnsibleJobStatus status) {
        handler.handle(event(status, null));

        verifyNoInteractions(listener);
    }

    @ParameterizedTest
    @EnumSource(value = CapabilityJobState.class, names = {"CREATED", "INSTALLED", "UNINSTALLED", "FAILED"})
    void eventsInOtherStatesAreIgnored(CapabilityJobState state) {
        job.setState(state);

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));
        handler.handle(event(AnsibleJobStatus.FAILED, null));

        verifyNoInteractions(listener);
    }

    @Test
    void duplicateEventAfterCompletionIsIgnored() {
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));
        // the state machine moved the job on
        job.setState(CapabilityJobState.INSTALLED);

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));

        verify(listener).onCapabilityInstalled(job, capabilityService);
    }

    @Test
    void eventOfAnotherAnsibleJobIsIgnored() {
        job.setState(CapabilityJobState.UNINSTALLING);
        job.setAnsibleJobId(UUID.randomUUID());

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));

        verifyNoInteractions(listener);
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"SUCCESSFUL", "FAILED"})
    void installEventWhileUninstallingIsIgnored(AnsibleJobStatus status) {
        // a redelivered event of the install job while the uninstall job is submitted (ansible job id not yet known)
        job.setState(CapabilityJobState.UNINSTALLING);
        job.setAnsibleJobId(null);

        handler.handle(event(INSTALL, status, null));

        verifyNoInteractions(listener);
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"SUCCESSFUL", "FAILED"})
    void uninstallEventWhileInstallingIsIgnored(AnsibleJobStatus status) {
        job.setAnsibleJobId(null);

        handler.handle(event(UNINSTALL, status, null));

        verifyNoInteractions(listener);
    }

    @Test
    void uninstallEventIsAcceptedWhileAnsibleJobIdIsUnknown() {
        // the event arrives before the id of the submitted uninstall job is stored
        job.setState(CapabilityJobState.UNINSTALLING);
        job.setAnsibleJobId(null);

        handler.handle(event(UNINSTALL, AnsibleJobStatus.SUCCESSFUL, null));

        verify(listener).onCapabilityUninstalled(eq(job), any());
    }

    @Test
    void foreignCorrelationTypeIsIgnored() {
        handler.handle(event("CLUSTER_CREATE", AnsibleJobStatus.SUCCESSFUL, null));

        verify(repository, never()).findById(any());
        verifyNoInteractions(listener);
    }

    @Test
    void eventIsAcceptedWhenAnsibleJobIdIsUnknown() {
        // outcome of the submission was unknown, the job id was never stored
        job.setAnsibleJobId(null);

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, null));

        verify(listener).onCapabilityInstalled(job, capabilityService);
    }

    @Test
    void unknownCapabilityJobIsIgnored() {
        when(repository.findById(any())).thenReturn(Optional.empty());

        handler.handle(new AnsibleJobEventMessage(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation(INSTALL, UUID.randomUUID().toString()), null, null, null));

        verifyNoInteractions(listener);
    }

    @Test
    void invalidCorrelationIdIsIgnored() {
        handler.handle(new AnsibleJobEventMessage(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation(INSTALL, "not-a-uuid"), null, null, null));

        verify(repository, never()).findById(any());
        verifyNoInteractions(listener);
    }

    @Test
    void nullStatusIsIgnored() {
        handler.handle(event(null, null));

        verifyNoInteractions(listener);
        verify(listener, never()).onCapabilityInstalled(any(), isNull());
    }
}
