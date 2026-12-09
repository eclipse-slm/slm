package org.eclipse.slm.resource_management.features.device_integration.discovery.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Date;
import java.util.UUID;

/**
 * A device the user has hidden from the discovery inbox. Stored per device (resource id), not per discovery result,
 * so that the device stays hidden in the results of all jobs, also of jobs that run later.
 */
@Entity
@Table(name = "ignored_discovered_resource")
public class IgnoredDiscoveredResource {

    @Id
    @Column(name = "resource_id", length = 36, nullable = false)
    private UUID resourceId;

    private Date ignoredAt = new Date();

    public IgnoredDiscoveredResource() {
    }

    public IgnoredDiscoveredResource(UUID resourceId) {
        this.resourceId = resourceId;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public void setResourceId(UUID resourceId) {
        this.resourceId = resourceId;
    }

    public Date getIgnoredAt() {
        return ignoredAt;
    }

    public void setIgnoredAt(Date ignoredAt) {
        this.ignoredAt = ignoredAt;
    }
}
