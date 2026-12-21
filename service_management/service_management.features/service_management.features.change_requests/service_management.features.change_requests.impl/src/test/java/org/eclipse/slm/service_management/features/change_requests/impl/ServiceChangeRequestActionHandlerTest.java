package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOfferingOrderHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceChangeRequestActionHandlerTest {

    private final ServiceInstancesHandler instances = mock(ServiceInstancesHandler.class);
    private final ServiceJobRegistry jobs = mock(ServiceJobRegistry.class);
    private final ServiceOfferingOrderHandler orders = mock(ServiceOfferingOrderHandler.class);
    private final ResourceAccess resourceAccess = mock(ResourceAccess.class);
    @SuppressWarnings("unchecked")
    private final ServiceChangeRequestActionHandler handler = new ServiceChangeRequestActionHandler(
            orders, instances, mock(ServiceOfferingVersionHandler.class), jobs,
            mock(ObjectProvider.class), resourceAccess);
    private final JwtAuthenticationToken system = mock(JwtAuthenticationToken.class);

    private ChangeRequest changeRequest(ChangeRequestAction action) {
        var cr = mock(ChangeRequest.class);
        when(cr.id()).thenReturn(UUID.randomUUID());
        when(cr.action()).thenReturn(action);
        when(cr.title()).thenReturn("title");
        when(cr.targetServiceInstanceId()).thenReturn(UUID.randomUUID());
        when(cr.toVersionId()).thenReturn(UUID.randomUUID());
        when(cr.executedOnBehalfOf()).thenReturn("alice");
        return cr;
    }

    @Test
    void rollbackRunsAsRollbackOrderOnBehalfOfTheApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.ROLLBACK);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var version = cr.toVersionId();
        var id = cr.id();
        verify(instances).rollbackServiceInstance(instance, version, "title", "alice", id, system);
        verify(instances, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateRunsAsUpdateOrderWithTheChangeRequestId() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var version = cr.toVersionId();
        var id = cr.id();
        verify(instances).updateServiceInstanceToVersion(instance, version, "title", "alice", id, system);
    }

    @Test
    void undeploymentRecordsChangeRequestAndApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.UNDEPLOY);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var id = cr.id();
        verify(instances).deleteServiceInstanceOfUser(instance, "alice", id, system);
    }

    @Test
    void deployedInstanceBelongsToTheRequestingPersonNotToTheApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.DEPLOY);
        when(cr.serviceOptionValues()).thenReturn(java.util.List.of());
        when(cr.requester()).thenReturn(new org.eclipse.slm.service_management.features.change_requests.api.Requester(
                "bob", "bob", org.eclipse.slm.service_management.features.change_requests.api.RequesterType.HUMAN));
        var order = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder.class);
        org.mockito.Mockito.doAnswer(inv -> {
            inv.<org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder>getArgument(2)
                    .setServiceInstanceId(UUID.randomUUID());
            return null;
        }).when(orders).orderServiceOfferingById(any(), any(), any(), any());

        handler.execute(cr, system);

        verify(orders).orderServiceOfferingById(any(), any(), order.capture(), any());
        org.assertj.core.api.Assertions.assertThat(order.getValue().getOwners()).containsExactly("/users/bob");
        org.assertj.core.api.Assertions.assertThat(order.getValue().getOnBehalfOf()).isEqualTo("alice");
        org.assertj.core.api.Assertions.assertThat(order.getValue().getChangeRequestId()).isEqualTo(cr.id());
    }

    private static JwtAuthenticationToken systemToken() {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                .subject("system-sa").claim("azp", "service_management").build();
        return new JwtAuthenticationToken(jwt, java.util.List.of());
    }

    private ChangeRequest agentDeploy(java.util.Set<String> ownerGroups) {
        var cr = changeRequest(ChangeRequestAction.DEPLOY);
        var resourceId = UUID.randomUUID();
        when(cr.targetResourceId()).thenReturn(resourceId);
        when(cr.requester()).thenReturn(new org.eclipse.slm.service_management.features.change_requests.api.Requester(
                "agent-sa", "agent", org.eclipse.slm.service_management.features.change_requests.api.RequesterType.AGENT));
        when(resourceAccess.currentOwnerGroups(any(), org.mockito.ArgumentMatchers.eq(resourceId))).thenReturn(ownerGroups);
        return cr;
    }

    @Test
    void instanceOfAnAgentBelongsToTheCurrentOwnerGroupsOfTheResourceAndTheAgentMayOnlyOperateIt() {
        var cr = agentDeploy(java.util.Set.of("/groups/maintenance", "/groups/line-1"));
        var access = handler.accessOfDeployment(cr, systemToken());
        org.assertj.core.api.Assertions.assertThat(access.owners())
                .containsExactly("/groups/line-1", "/groups/maintenance");
        org.assertj.core.api.Assertions.assertThat(access.operators()).containsExactly("/users/agent-sa");
    }

    @Test
    void instanceOfAnAgentOnAResourceWithoutOwnerGroupsBelongsToThePersonWhoseRightsWereChecked() {
        var cr = agentDeploy(java.util.Set.of());
        var access = handler.accessOfDeployment(cr, systemToken());
        org.assertj.core.api.Assertions.assertThat(access.owners()).containsExactly("/users/alice");
        org.assertj.core.api.Assertions.assertThat(access.operators()).containsExactly("/users/agent-sa");
    }

    @Test
    void deploymentFailsClosedIfTheOwnerGroupsCannotBeRead() {
        var cr = agentDeploy(java.util.Set.of());
        when(resourceAccess.currentOwnerGroups(any(), any())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.accessOfDeployment(cr, systemToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
