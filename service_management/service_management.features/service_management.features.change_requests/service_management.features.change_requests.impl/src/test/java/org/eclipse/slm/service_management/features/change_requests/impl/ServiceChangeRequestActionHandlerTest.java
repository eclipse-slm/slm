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
    @SuppressWarnings("unchecked")
    private final ServiceChangeRequestActionHandler handler = new ServiceChangeRequestActionHandler(
            mock(ServiceOfferingOrderHandler.class), instances, mock(ServiceOfferingVersionHandler.class), jobs,
            mock(ObjectProvider.class));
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
}
