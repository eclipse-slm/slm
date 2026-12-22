package org.eclipse.slm.resource_management.features.capabilities.query;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/** Values of a module that extends the device query, see {@link TestApplication#ratingExtension()}. */
@Entity
@Table(name = "test_device_rating")
class DeviceRating {

    @Id
    @Column(name = "resource_id", length = 36, nullable = false)
    private UUID resourceId;

    /** Null: not rated yet. */
    @Column(name = "stars")
    private Integer stars;

    protected DeviceRating() {
    }

    DeviceRating(UUID resourceId, Integer stars) {
        this.resourceId = resourceId;
        this.stars = stars;
    }
}
