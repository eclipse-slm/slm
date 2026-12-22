package org.eclipse.slm.resource_management.common.location

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.util.UUID

/**
 * A place devices stand at. Locations form a tree through [parentId]; a location without parent is a top level one.
 *
 * The name is unique below a parent. The unique constraint does not cover top level locations (a database treats
 * every NULL as different), so [LocationHandler] checks the names of all levels itself.
 */
@Entity
@Table(uniqueConstraints = [UniqueConstraint(name = "uk_location_parent_name", columnNames = ["parent_id", "name"])],
    indexes = [Index(name = "idx_location_parent", columnList = "parent_id")])
data class Location(
    @Id
    @Column(name = "uuid", length = 36, unique = true, nullable = false)
    var id : UUID,

    @Column(name="name", nullable = false)
    var name: String,

    /** The location this one belongs to; null: top level. */
    @Column(name = "parent_id", length = 36)
    var parentId: UUID?,

    /** What the location is; null: not specified. Informative only, it does not restrict the tree. */
    @Enumerated(EnumType.STRING)
    @Column(name = "level", length = 16)
    var level: LocationLevel?
) {
    constructor(id: UUID, name: String) : this(id, name, null, null)

    constructor(name: String) : this(UUID.randomUUID(), name)

    constructor(): this(UUID.randomUUID(), "")
}
