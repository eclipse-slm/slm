package org.eclipse.slm.resource_management.common.access;

import org.eclipse.slm.common.access.AccessControlObjectRef;
import org.eclipse.slm.common.access.AccessControlPolicy;
import org.eclipse.slm.common.access.AccessControlPolicyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(OwnerGroupUsage.class)
public class OwnerGroupUsageTest {

    @Autowired
    private AccessControlPolicyRepository repository;

    @Autowired
    private OwnerGroupUsage ownerGroupUsage;

    private void savePolicy(String subject, String objectType, UUID objectId) {
        var policy = new AccessControlPolicy();
        policy.setName(objectType + "_" + objectId);
        policy.getSubjects().add(subject);
        policy.getObjects().add(new AccessControlObjectRef(objectType, objectId));
        this.repository.save(policy);
    }

    @Test
    public void countsObjectsPerTypeOfTheGroupOnly() {
        var resourceId = UUID.randomUUID();
        this.savePolicy("/userGroups/team-a", AccessControlObjectType.RESOURCE, resourceId);
        this.savePolicy("/userGroups/team-a", AccessControlObjectType.RESOURCE, UUID.randomUUID());
        this.savePolicy("/userGroups/team-a", AccessControlObjectType.REMOTE_ACCESS, UUID.randomUUID());
        this.savePolicy("/userGroups/team-b", AccessControlObjectType.RESOURCE, UUID.randomUUID());

        var usage = this.ownerGroupUsage.countObjectsByType("/userGroups/team-a");

        assertEquals(Map.of(AccessControlObjectType.RESOURCE, 2L, AccessControlObjectType.REMOTE_ACCESS, 1L), usage);
    }

    @Test
    public void groupWithoutPoliciesOwnsNothing() {
        assertTrue(this.ownerGroupUsage.countObjectsByType("/userGroups/unknown").isEmpty());
    }
}
