package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessControlService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({OwnerGroupUsage.class, AccessControlService.class})
public class OwnerGroupUsageTest {

    @Autowired
    private AccessControlService accessControlService;

    @Autowired
    private OwnerGroupUsage ownerGroupUsage;

    @Test
    public void countsTheServiceInstancesOfTheGroup() {
        var instanceId = UUID.randomUUID();
        this.accessControlService.createSingleObjectPolicy("si_" + instanceId, "/userGroups/team-a",
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, instanceId);
        this.accessControlService.createSingleObjectPolicy("si_other", "/userGroups/team-b",
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, UUID.randomUUID());

        assertThat(this.ownerGroupUsage.countObjectsByType("/userGroups/team-a"))
                .isEqualTo(Map.of(ServiceInstanceObjectTypes.SERVICE_INSTANCE, 1L));
        assertThat(this.ownerGroupUsage.countObjectsByType("/userGroups/none")).isEmpty();
    }
}
