package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ChangeLogServiceImpl.class, InstanceProvenanceService.class, ChangeLogRetentionJob.class})
@TestPropertySource(properties = "service-management.change-log.undeployed-retention=1s")
class ChangeLogRetentionJobTest {

    @Autowired ChangeLogRetentionJob job;
    @Autowired ChangeLogServiceImpl changeLog;
    @Autowired InstanceProvenanceService provenance;
    @MockitoBean ServiceInstanceAasHandler aasHandler;

    private void log(UUID instance, String action) {
        changeLog.append(instance, new ChangeLogEntry(UUID.randomUUID(), Instant.now(), action, null, null, null, null,
                null, List.of(), List.of(), null, null, null, null, null, java.util.Map.of()));
    }

    @Test
    void deletesExpiredUndeployedAndFailedInstancesButKeepsDeployedOnes() throws Exception {
        var undeployed = UUID.randomUUID();
        var failedFirstDeploy = UUID.randomUUID();
        var deployed = UUID.randomUUID();
        for (var id : List.of(undeployed, failedFirstDeploy, deployed)) log(id, "INSTALLED");
        provenance.record(undeployed, UUID.randomUUID(), UUID.randomUUID(), InstanceProvenanceService.UNDEPLOYED, List.of("/users/a"));
        provenance.record(failedFirstDeploy, UUID.randomUUID(), UUID.randomUUID(), InstanceProvenanceService.FAILED, List.of("/users/a"));
        provenance.record(deployed, UUID.randomUUID(), UUID.randomUUID(), InstanceProvenanceService.DEPLOYED, List.of("/users/a"));
        Thread.sleep(1200);

        job.deleteExpired();

        assertThat(changeLog.getEntries(undeployed)).isEmpty();
        assertThat(changeLog.getEntries(failedFirstDeploy)).isEmpty();
        assertThat(provenance.find(undeployed)).isEmpty();
        assertThat(provenance.find(failedFirstDeploy)).isEmpty();
        assertThat(changeLog.getEntries(deployed)).hasSize(1);
        assertThat(provenance.find(deployed)).isPresent();
        verify(aasHandler).deleteAas(undeployed);
        verify(aasHandler).deleteAas(failedFirstDeploy);
    }
}
