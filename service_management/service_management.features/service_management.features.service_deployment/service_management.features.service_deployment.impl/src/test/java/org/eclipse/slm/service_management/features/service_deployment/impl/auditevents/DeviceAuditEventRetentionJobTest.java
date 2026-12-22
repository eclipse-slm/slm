package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogProperties;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceAuditEventRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-12-15T04:00:00Z");

    private DeviceAuditEventJpaRepository repository;
    private InstanceProvenanceAccess provenanceAccess;
    private ServiceInstancePersistence serviceInstancePersistence;
    private DeviceAuditEventProperties properties;
    private ChangeLogProperties changeLogProperties;
    private DeviceAuditEventRetentionJob job;

    @BeforeEach
    void setUp() {
        repository = mock(DeviceAuditEventJpaRepository.class);
        provenanceAccess = mock(InstanceProvenanceAccess.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        when(serviceInstancePersistence.getByIdUnfiltered(any())).thenReturn(Optional.empty());
        properties = new DeviceAuditEventProperties();
        changeLogProperties = new ChangeLogProperties();
        job = new DeviceAuditEventRetentionJob(repository, provenanceAccess, serviceInstancePersistence, properties,
                changeLogProperties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void eventsAreDeletedWithTheRetentionOfTheChangeLog() {
        changeLogProperties.setRetention(Duration.ofDays(100));

        job.applyRetention();

        verify(repository).deleteReceivedBefore(NOW.minus(Duration.ofDays(100)));
    }

    @Test
    void eventsADeviceMayStillResendAreKept() {
        changeLogProperties.setRetention(Duration.ofDays(1));
        properties.setMaxAge(Duration.ofDays(30));

        job.applyRetention();

        verify(repository).deleteReceivedBefore(NOW.minus(Duration.ofDays(30)));
    }

    @Test
    void retentionZeroKeepsEventsOfKnownInstances() {
        changeLogProperties.setRetention(Duration.ZERO);

        job.applyRetention();

        verify(repository, never()).deleteReceivedBefore(any());
    }

    @Test
    void onlyEventsOfInstancesTheSlmDoesNotKnowAreDeletedAsAWhole() {
        var inProvenance = UUID.randomUUID();
        var liveOnly = UUID.randomUUID();
        var failing = UUID.randomUUID();
        var gone = UUID.randomUUID();
        when(repository.findServiceInstanceIds()).thenReturn(List.of(inProvenance, liveOnly, failing, gone));
        when(provenanceAccess.exists(inProvenance)).thenReturn(true);
        when(serviceInstancePersistence.getByIdUnfiltered(liveOnly)).thenReturn(Optional.of(mock(ServiceInstance.class)));
        when(provenanceAccess.exists(failing)).thenThrow(new IllegalStateException("database not reachable"));

        job.applyRetention();

        verify(repository).deleteOfServiceInstance(gone);
        verify(repository, never()).deleteOfServiceInstance(inProvenance);
        verify(repository, never()).deleteOfServiceInstance(liveOnly);
        verify(repository, never()).deleteOfServiceInstance(failing);
    }
}
