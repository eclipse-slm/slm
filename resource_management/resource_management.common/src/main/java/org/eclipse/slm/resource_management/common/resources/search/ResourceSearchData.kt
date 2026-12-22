package org.eclipse.slm.resource_management.common.resources.search

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * Copy of the properties of a device that live in its AAS, so that the devices can be searched, filtered, sorted and
 * counted in the database. The AAS stays the source; [ResourceSearchDataUpdater] keeps the copy current.
 *
 * A table of its own instead of columns of the resource: the resource is saved as a whole in many places, which
 * would write back outdated values.
 */
@Entity
@Table(name = "resource_search_data", indexes = [
    Index(name = "idx_resource_search_product", columnList = "product"),
    Index(name = "idx_resource_search_manufacturer", columnList = "manufacturer")
])
class ResourceSearchData(
    @field:Id
    @field:Column(name = "resource_id", length = 36, nullable = false)
    var resourceId: UUID
) {
    constructor() : this(UUID(0L, 0L))

    /** Product designation (or product type) of the digital nameplate; null: unknown. */
    @field:Column(name = "product")
    var product: String? = null

    @field:Column(name = "manufacturer")
    var manufacturer: String? = null

    /** Latest firmware version if it is newer than the installed one; null: no update known. */
    @field:Column(name = "available_firmware_version")
    var availableFirmwareVersion: String? = null

    /** When the values were last read from the AAS. */
    @field:Column(name = "updated_at")
    var updatedAt: Instant? = null
}
