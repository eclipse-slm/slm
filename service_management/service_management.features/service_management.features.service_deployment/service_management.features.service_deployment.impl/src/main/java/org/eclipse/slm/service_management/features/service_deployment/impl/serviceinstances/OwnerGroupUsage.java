package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.TreeMap;

/**
 * Counts the objects (per object type) that a group is a subject of in the access policies of this service. Used by
 * the platform management before it deletes a shared user group: a group that still owns objects must not be deleted,
 * otherwise a new group with the same path would inherit the access to them.
 */
@Component
public class OwnerGroupUsage {

    static final String QUERY = "SELECT o.objectType, COUNT(DISTINCT o.objectId) FROM AccessControlPolicy p "
            + "JOIN p.objects o JOIN p.subjects s WHERE s = :group GROUP BY o.objectType";

    private final EntityManager entityManager;

    public OwnerGroupUsage(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public Map<String, Long> countObjectsByType(String fullPathGroupId) {
        var result = new TreeMap<String, Long>();
        var rows = this.entityManager.createQuery(QUERY, Object[].class)
                .setParameter("group", fullPathGroupId)
                .getResultList();
        for (var row : rows) {
            result.put((String) row[0], (Long) row[1]);
        }
        return result;
    }
}
