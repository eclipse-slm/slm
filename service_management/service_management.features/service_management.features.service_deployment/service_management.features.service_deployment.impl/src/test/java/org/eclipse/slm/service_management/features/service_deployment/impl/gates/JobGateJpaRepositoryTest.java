package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = GatesTestApplication.class)
class JobGateJpaRepositoryTest {

    @Autowired
    private GatedServiceJobJpaRepository jobs;

    @Test
    void gatedJobQueries() {
        var instanceId = UUID.randomUUID();
        var waiting = job(instanceId, GatedJobState.WAITING);
        job(instanceId, GatedJobState.STARTED);
        job(UUID.randomUUID(), GatedJobState.WAITING);

        assertThat(jobs.findByState(GatedJobState.WAITING)).hasSize(2);
        assertThat(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING))
                .extracting(GatedServiceJob::getId).containsExactly(waiting.getId());
        assertThat(jobs.findByServiceInstanceId(instanceId)).hasSize(2);
        var found = jobs.findById(waiting.getId()).orElseThrow();
        assertThat(found.getType()).isEqualTo(GatedJobType.UPDATE);
        assertThat(found.getReason()).isEqualTo("security fix");
    }

    @Test
    void serviceOptionValuesOfWaitingDeploymentRoundTrip() {
        var job = new GatedServiceJob(UUID.randomUUID());
        job.setType(GatedJobType.DEPLOY);
        job.setResourceId(UUID.randomUUID());
        job.setServiceInstanceId(UUID.randomUUID());
        job.setRequestedBy("u");
        job.setProfileId(UUID.randomUUID());
        job.setDeadline(new Date());
        job.setServiceOptionValues(List.of(new ServiceOptionValue("port", 8080), new ServiceOptionValue("name", "press")));
        jobs.saveAndFlush(job);

        var found = jobs.findById(job.getId()).orElseThrow();
        assertThat(found.getServiceOptionValues()).extracting(ServiceOptionValue::getServiceOptionId)
                .containsExactly("port", "name");
        assertThat(found.getServiceOptionValues().get(0).getValue()).isEqualTo(8080);
        assertThat(found.getServiceOptionValues().get(1).getValue()).isEqualTo("press");
    }

    private GatedServiceJob job(UUID instanceId, GatedJobState state) {
        var job = new GatedServiceJob(UUID.randomUUID());
        job.setType(GatedJobType.UPDATE);
        job.setState(state);
        job.setResourceId(UUID.randomUUID());
        job.setServiceInstanceId(instanceId);
        job.setRequestedBy("u");
        job.setReason("security fix");
        job.setProfileId(UUID.randomUUID());
        job.setDeadline(new Date());
        return jobs.saveAndFlush(job);
    }
}
