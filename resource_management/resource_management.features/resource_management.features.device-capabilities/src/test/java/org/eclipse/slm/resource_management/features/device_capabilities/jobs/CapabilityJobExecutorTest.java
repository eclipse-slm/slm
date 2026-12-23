package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.Action;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CapabilityJobExecutorTest {

    private static final int CONFIG_TIMEOUT = 15;

    private AnsibleJobSubmitter submitter;
    private DeviceCapabilityServicePersistence persistence;
    private CapabilityJobExecutorListener listener;
    private DeploymentCapability capability;
    private UUID resourceId;
    private CapabilityService capabilityService;
    private CapabilityJob capabilityJob;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        submitter = mock(AnsibleJobSubmitter.class);
        persistence = mock(DeviceCapabilityServicePersistence.class);
        listener = mock(CapabilityJobExecutorListener.class);
        capability = CapabilityJobTestData.capability();
        resourceId = UUID.randomUUID();
        capabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, false);
        capabilityJob = CapabilityJobTestData.job(resourceId, capability.getId(), CapabilityJobState.CREATED);
        capabilityJob.setConfigParameters(new java.util.HashMap<>(Map.of("username", "u", "password", "secret-pw")));
        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job(ansibleJobId));
    }

    private CapabilityJobExecutor executor(CapabilityService service) {
        var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT);
        return factory.create(capabilityJob, service, listener);
    }

    private static AnsibleJobDTO job(UUID id) {
        return new AnsibleJobDTO(id, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private record Submitted(String token, AnsibleActionDTO action, UUID resourceId, String serviceName,
                             Map<String, Object> vars, Map<String, String> secretVars, JobCorrelation correlation) {
    }

    @SuppressWarnings("unchecked")
    private Submitted captureSubmit() {
        var token = ArgumentCaptor.forClass(String.class);
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        var resource = ArgumentCaptor.forClass(UUID.class);
        var serviceName = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(submitter).submit(token.capture(), action.capture(), resource.capture(), serviceName.capture(),
                vars.capture(), secretVars.capture(), correlation.capture());
        return new Submitted(token.getValue(), action.getValue(), resource.getValue(), serviceName.getValue(),
                vars.getValue(), secretVars.getValue(), correlation.getValue());
    }

    @Nested
    class Install {

        @Test
        void submitsJobWithVarsCorrelationAndServiceNameButWithoutSecrets() {
            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            var submitted = captureSubmit();
            assertThat(submitted.token()).isEqualTo(CapabilityJobTestData.USER_TOKEN);
            assertThat(submitted.action().playbook()).isEqualTo("install.yml");
            assertThat(submitted.action().repo()).isEqualTo(CapabilityJobTestData.REPO);
            assertThat(submitted.resourceId()).isEqualTo(resourceId);
            assertThat(submitted.serviceName()).isEqualTo(capabilityService.getServiceName());
            assertThat(submitted.vars()).containsOnlyKeys("resource_id", "service_name", "supported_connection_types");
            assertThat(submitted.vars()).containsEntry("resource_id", resourceId.toString())
                    .containsEntry("service_name", capabilityService.getServiceName());
            assertThat((List<String>) submitted.vars().get("supported_connection_types")).containsExactly("ssh", "winssh");
            assertThat(submitted.vars().toString()).doesNotContain("secret-pw", CapabilityJobTestData.USER_TOKEN);
            assertThat(submitted.secretVars()).isEmpty();
            assertThat(submitted.correlation()).isEqualTo(new JobCorrelation("CAPABILITY_INSTALL", capabilityJob.getId().toString()));
        }

        @Test
        void passesIssuedResourceCertificateAsSecretVarsIfActionRequestsIt() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setIssueResourceCertificate(true);
            var issuer = mock(ResourceCertificateIssuer.class);
            when(issuer.issueSecretVars(eq(resourceId), any()))
                    .thenReturn(Map.of("resource_certificate", "CERT", "resource_private_key", "KEY"));
            var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT, issuer, null);

            factory.create(capabilityJob, capabilityService, listener)
                    .installCapabilityOnResource(CapabilityJobTestData.jwt());

            var submitted = captureSubmit();
            assertThat(submitted.secretVars()).containsEntry("resource_certificate", "CERT")
                    .containsEntry("resource_private_key", "KEY");
            assertThat(submitted.vars().toString()).doesNotContain("KEY");
        }

        @Test
        void failsTheJobWithoutSubmittingIfTheCertificateCannotBeIssued() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setIssueResourceCertificate(true);
            var issuer = mock(ResourceCertificateIssuer.class);
            when(issuer.issueSecretVars(any(), any())).thenThrow(new IllegalStateException("vault said KEY"));
            var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT, issuer, null);

            factory.create(capabilityJob, capabilityService, listener)
                    .installCapabilityOnResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(submitter);
            var error = ArgumentCaptor.forClass(Exception.class);
            verify(listener).onError(eq(capabilityJob), eq(capabilityService), error.capture());
            assertThat(error.getValue().getMessage()).doesNotContain("KEY");
        }

        @Test
        void passesIssuedResourceClientCredentialsAsSecretVarsIfActionRequestsIt() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setIssueResourceClientCredentials(true);
            var issuer = mock(ResourceClientCredentialsIssuer.class);
            when(issuer.issueSecretVars(resourceId)).thenReturn(Map.of(
                    "resource_client_id", "slm-resource-" + resourceId, "resource_client_secret", "CLIENT-SECRET"));
            var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT, null, issuer);

            factory.create(capabilityJob, capabilityService, listener)
                    .installCapabilityOnResource(CapabilityJobTestData.jwt());

            var submitted = captureSubmit();
            assertThat(submitted.secretVars()).containsOnly(
                    Map.entry("resource_client_id", "slm-resource-" + resourceId),
                    Map.entry("resource_client_secret", "CLIENT-SECRET"));
            assertThat(submitted.vars().toString()).doesNotContain("CLIENT-SECRET");
            verifyNoInteractions(listener);
        }

        @Test
        void passesCertificateAndClientCredentialsTogetherIfActionRequestsBoth() {
            var action = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);
            action.setIssueResourceCertificate(true);
            action.setIssueResourceClientCredentials(true);
            var certificateIssuer = mock(ResourceCertificateIssuer.class);
            when(certificateIssuer.issueSecretVars(eq(resourceId), any()))
                    .thenReturn(Map.of("resource_certificate", "CERT", "resource_private_key", "KEY"));
            var clientIssuer = mock(ResourceClientCredentialsIssuer.class);
            when(clientIssuer.issueSecretVars(resourceId))
                    .thenReturn(Map.of("resource_client_id", "ID", "resource_client_secret", "SECRET"));
            var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT, certificateIssuer, clientIssuer);

            factory.create(capabilityJob, capabilityService, listener)
                    .installCapabilityOnResource(CapabilityJobTestData.jwt());

            assertThat(captureSubmit().secretVars()).containsOnlyKeys("resource_certificate", "resource_private_key",
                    "resource_client_id", "resource_client_secret");
        }

        @Test
        void failsTheJobWithoutSubmittingIfTheClientCredentialsCannotBeIssued() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setIssueResourceClientCredentials(true);
            var issuer = mock(ResourceClientCredentialsIssuer.class);
            when(issuer.issueSecretVars(any())).thenThrow(new IllegalStateException("keycloak said SECRET"));
            var factory = new CapabilityJobExecutorFactory(submitter, persistence, CONFIG_TIMEOUT, null, issuer);

            factory.create(capabilityJob, capabilityService, listener)
                    .installCapabilityOnResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(submitter);
            var error = ArgumentCaptor.forClass(Exception.class);
            verify(listener).onError(eq(capabilityJob), eq(capabilityService), error.capture());
            assertThat(error.getValue().getMessage()).contains("Keycloak client credentials").doesNotContain("SECRET");
        }

        @Test
        void failsTheJobIfClientCredentialsAreRequestedButNoIssuerIsAvailable() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setIssueResourceClientCredentials(true);

            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(submitter);
            verify(listener).onError(eq(capabilityJob), eq(capabilityService), any());
        }

        @Test
        void storesAnsibleJobIdOnCapabilityJob() {
            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            assertThat(capabilityJob.getAnsibleJobId()).isEqualTo(ansibleJobId);
            verifyNoInteractions(listener);
        }

        @Test
        void usesConfiguredTimeoutWhenActionHasNone() {
            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            assertThat(captureSubmit().action().timeoutMinutes()).isEqualTo(CONFIG_TIMEOUT);
        }

        @Test
        void actionTimeoutWinsOverConfiguredTimeout() {
            ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setTimeoutMinutes(42);

            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            assertThat(captureSubmit().action().timeoutMinutes()).isEqualTo(42);
        }

        @Test
        void rejectsNonAnsibleInstallAction() {
            capability.getActions().put(ActionType.INSTALL, new Action("OtherAction") {
            });

            assertThatThrownBy(() -> executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt()))
                    .isInstanceOf(CapabilityJobRuntimeException.class);
            verifyNoInteractions(submitter);
        }

        @Test
        void rejectsMissingInstallAction() {
            capability.getActions().remove(ActionType.INSTALL);

            assertThatThrownBy(() -> executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt()))
                    .isInstanceOf(CapabilityJobRuntimeException.class);
            verifyNoInteractions(submitter);
        }

        @Test
        void rejectsMissingUserToken() {
            assertThatThrownBy(() -> executor(capabilityService).installCapabilityOnResource(null))
                    .isInstanceOf(CapabilityJobRuntimeException.class);
            verifyNoInteractions(submitter);
        }

        @Test
        void rejectionIsReportedAsErrorWithSanitizedMessage() {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND));

            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            var error = ArgumentCaptor.forClass(Exception.class);
            verify(listener).onError(eq(capabilityJob), eq(capabilityService), error.capture());
            assertThat(error.getValue().getMessage())
                    .contains("HTTP 404").contains("RESOURCE_NOT_FOUND")
                    .doesNotContain(CapabilityJobTestData.USER_TOKEN);
            assertThat(capabilityJob.getAnsibleJobId()).isNull();
        }

        @Test
        void unknownOutcomeKeepsStateAndLogsMessage() {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

            executor(capabilityService).installCapabilityOnResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(listener);
            assertThat(capabilityJob.getState()).isEqualTo(CapabilityJobState.CREATED);
            assertThat(capabilityJob.getLogMessages()).anySatisfy(m -> assertThat(m)
                    .contains("Outcome unknown, waiting for job event"));
            // never re-submitted
            verify(submitter).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        }
    }

    @Nested
    class Uninstall {

        @Test
        void setsConsulStatusToUninstallBeforeSubmittingJob() {
            executor(capabilityService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt());

            InOrder order = inOrder(persistence, submitter);
            order.verify(persistence).updateCapabilityService((DeviceCapabilityService) capabilityService);
            order.verify(submitter).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
            assertThat(capabilityService.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        }

        @Test
        void submitsUninstallJob() {
            executor(capabilityService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt());

            var submitted = captureSubmit();
            assertThat(submitted.action().playbook()).isEqualTo("uninstall.yml");
            assertThat(submitted.action().timeoutMinutes()).isEqualTo(CONFIG_TIMEOUT);
            assertThat(submitted.resourceId()).isEqualTo(resourceId);
            assertThat(submitted.serviceName()).isEqualTo(capabilityService.getServiceName());
            assertThat(submitted.vars()).containsOnlyKeys("resource_id", "service_name", "supported_connection_types");
            assertThat((List<String>) submitted.vars().get("supported_connection_types")).containsExactly("ssh");
            assertThat(submitted.secretVars()).isEmpty();
            assertThat(submitted.correlation()).isEqualTo(new JobCorrelation("CAPABILITY_UNINSTALL", capabilityJob.getId().toString()));
            assertThat(capabilityJob.getAnsibleJobId()).isEqualTo(ansibleJobId);
        }

        @Test
        void managedCapabilityStartsNoJob() {
            var managedService = CapabilityJobTestData.capabilityService(capability, resourceId, true);

            executor(managedService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(submitter);
            verify(persistence, never()).updateCapabilityService(any());
        }

        @Test
        void rejectsNonAnsibleUninstallAction() {
            capability.getActions().put(ActionType.UNINSTALL, new Action("OtherAction") {
            });

            assertThatThrownBy(() -> executor(capabilityService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt()))
                    .isInstanceOf(CapabilityJobRuntimeException.class);
            verifyNoInteractions(submitter);
        }

        @Test
        void rejectionIsReportedAsError() {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED));

            executor(capabilityService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt());

            var error = ArgumentCaptor.forClass(Exception.class);
            verify(listener).onError(eq(capabilityJob), eq(capabilityService), error.capture());
            assertThat(error.getValue().getMessage()).contains("HTTP 403").contains("AUTHORIZATION_FAILED");
        }

        @Test
        void unknownOutcomeKeepsStateAndLogsMessage() {
            capabilityJob.setState(CapabilityJobState.INSTALLED);
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(200, AnsibleJobErrorCode.INTERNAL_ERROR, true));

            executor(capabilityService).uninstallCapabilityFromResource(CapabilityJobTestData.jwt());

            verifyNoInteractions(listener);
            assertThat(capabilityJob.getState()).isEqualTo(CapabilityJobState.INSTALLED);
            assertThat(capabilityJob.getLogMessages()).anySatisfy(m -> assertThat(m)
                    .contains("Outcome unknown, waiting for job event"));
        }
    }
}
