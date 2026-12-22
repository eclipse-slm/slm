package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrphanedInstanceClientCleanupTest {

    private final ServiceInstanceClientCredentialsIssuer issuer = mock(ServiceInstanceClientCredentialsIssuer.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceJobRegistry registry = mock(ServiceJobRegistry.class);
    private final OrphanedInstanceClientCleanup cleanup = new OrphanedInstanceClientCleanup(issuer, persistence, registry);
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(issuer.findServiceInstanceIdsWithClient()).thenReturn(Set.of(id));
        when(persistence.getByIdUnfiltered(any())).thenReturn(Optional.empty());
    }

    @Test
    void deletesOnlyAfterTheSecondConsecutiveCheck() {
        cleanup.deleteOrphanedClients();
        verify(issuer, never()).deleteClient(any());

        cleanup.deleteOrphanedClients();
        verify(issuer).deleteClient(id);
    }

    @Test
    void keepsClientsOfExistingInstances() {
        when(persistence.getByIdUnfiltered(id)).thenReturn(Optional.of(mock(ServiceInstance.class)));

        cleanup.deleteOrphanedClients();
        cleanup.deleteOrphanedClients();

        verify(issuer, never()).deleteClient(any());
    }

    @Test
    void aRunningOperationStartsTheWaitAgain() {
        when(registry.isOperationRunning(id)).thenReturn(false, true, false, false);

        cleanup.deleteOrphanedClients();
        cleanup.deleteOrphanedClients();
        cleanup.deleteOrphanedClients();
        verify(issuer, never()).deleteClient(any());

        cleanup.deleteOrphanedClients();
        verify(issuer).deleteClient(id);
    }

    @Test
    void deletesNothingIfTheInstancesCannotBeRead() {
        cleanup.deleteOrphanedClients();
        when(persistence.getByIdUnfiltered(any())).thenThrow(new IllegalStateException("database down"));

        cleanup.deleteOrphanedClients();

        verify(issuer, never()).deleteClient(any());
    }
}
