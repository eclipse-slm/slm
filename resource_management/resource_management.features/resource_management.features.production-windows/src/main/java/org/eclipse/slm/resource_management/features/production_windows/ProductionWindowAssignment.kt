package org.eclipse.slm.resource_management.features.production_windows

import jakarta.persistence.*
import java.util.*

/**
 * The production window ([ProductionWindowProfile]) of a resource (device or cluster). A resource without assignment has no
 * window: its jobs start right away.
 */
@Entity
@Table(name = "production_window_assignment")
class ProductionWindowAssignment(

    @Id
    @Column(length = 36)
    var resourceId: UUID? = null,

    @Column(length = 36, nullable = false)
    var profileId: UUID? = null

)
