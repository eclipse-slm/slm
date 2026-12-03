package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.VaultClientKv;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilitiesConsulClient;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Mocked collaborators of the cluster function classes; the {@link ClusterJobRegistry} is real. */
class ClusterFunctionsFixture {

    final NotificationMessageSender notificationMessageSender = mock(NotificationMessageSender.class);
    final MultiTenantKeycloakRegistration keycloakRegistration = mock(MultiTenantKeycloakRegistration.class);
    final KeycloakAdminClient keycloakAdminClient = mock(KeycloakAdminClient.class);
    final ConsulClientFactory consulClientFactory = mock(ConsulClientFactory.class);
    final ConsulClient consulAdminClient = mock(ConsulClient.class, RETURNS_DEEP_STUBS);
    final CapabilitiesConsulClient capabilitiesConsulClient = mock(CapabilitiesConsulClient.class);
    final MultiHostCapabilitiesConsulClient multiHostConsulClient = mock(MultiHostCapabilitiesConsulClient.class);
    final VaultClientFactory vaultClientFactory = mock(VaultClientFactory.class);
    final VaultClient vaultAdminClient = mock(VaultClient.class, RETURNS_DEEP_STUBS);
    final VaultClientKv resourcesKv = mock(VaultClientKv.class);
    final RemoteAccessManager remoteAccessManager = mock(RemoteAccessManager.class);
    final AnsibleJobSubmitter submitter = mock(AnsibleJobSubmitter.class);
    final ClusterJobRegistry registry = new ClusterJobRegistry(submitter, ClusterTestData.JOB_TIMEOUT_MINUTES,
                ClusterTestData.STALE_GRACE_MINUTES);
    final UUID ansibleJobId = UUID.randomUUID();

    ClusterFunctionsFixture() {
        when(consulClientFactory.createAdminClient()).thenReturn(consulAdminClient);
        when(vaultClientFactory.createAdminClient()).thenReturn(vaultAdminClient);
        when(vaultAdminClient.kv("resources")).thenReturn(resourcesKv);
        when(vaultAdminClient.auth().getJwtAuthMethod().getAccessor()).thenReturn("");
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(ClusterTestData.job(ansibleJobId));
    }

    ClusterCreateFunctions createFunctions() {
        return new ClusterCreateFunctions(notificationMessageSender, keycloakRegistration, consulClientFactory,
                capabilitiesConsulClient, multiHostConsulClient, vaultClientFactory, remoteAccessManager, registry, keycloakAdminClient);
    }

    ClusterScaleFunctions scaleFunctions() {
        return new ClusterScaleFunctions(notificationMessageSender, keycloakRegistration, consulClientFactory,
                capabilitiesConsulClient, multiHostConsulClient, vaultClientFactory, remoteAccessManager, registry);
    }

    ClusterDeleteFunctions deleteFunctions() {
        return new ClusterDeleteFunctions(notificationMessageSender, keycloakRegistration, consulClientFactory,
                capabilitiesConsulClient, multiHostConsulClient, vaultClientFactory, remoteAccessManager, registry, keycloakAdminClient);
    }

    record Submitted(String token, AnsibleActionDTO action, List<AnsibleJobTargetDTO> targets, String serviceName,
                     Map<String, Object> vars, Map<String, String> secretVars, JobCorrelation correlation,
                     String secretOutputPath) {
    }

    @SuppressWarnings("unchecked")
    Submitted captureSubmit() {
        var token = ArgumentCaptor.forClass(String.class);
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<List<AnsibleJobTargetDTO>> targets = ArgumentCaptor.forClass(List.class);
        var serviceName = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        var secretOutputPath = ArgumentCaptor.forClass(String.class);
        verify(submitter).submitToTargets(token.capture(), action.capture(), targets.capture(), serviceName.capture(),
                vars.capture(), secretVars.capture(), correlation.capture(), secretOutputPath.capture());
        return new Submitted(token.getValue(), action.getValue(), targets.getValue(), serviceName.getValue(),
                vars.getValue(), secretVars.getValue(), correlation.getValue(), secretOutputPath.getValue());
    }
}
