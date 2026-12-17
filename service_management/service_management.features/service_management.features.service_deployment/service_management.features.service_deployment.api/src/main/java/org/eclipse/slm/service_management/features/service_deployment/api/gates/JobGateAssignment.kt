package org.eclipse.slm.service_management.features.service_deployment.api.gates

import jakarta.persistence.*
import java.util.*

/**
 * The production window ([JobGateProfile]) of a resource (device or cluster). A resource without assignment has no
 * window: its service jobs start right away.
 */
@Entity
@Table(name = "job_gate_assignment")
class JobGateAssignment(

    @Id
    @Column(length = 36)
    var resourceId: UUID? = null,

    @Column(length = 36, nullable = false)
    var profileId: UUID? = null

)
