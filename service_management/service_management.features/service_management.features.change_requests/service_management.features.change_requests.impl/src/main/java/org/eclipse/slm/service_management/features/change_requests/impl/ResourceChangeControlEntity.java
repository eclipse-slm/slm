package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "change_control_resource")
class ResourceChangeControlEntity {

    @Id
    UUID resourceId;

    boolean enabled;

    protected ResourceChangeControlEntity() {
    }

    ResourceChangeControlEntity(UUID resourceId, boolean enabled) {
        this.resourceId = resourceId;
        this.enabled = enabled;
    }
}
