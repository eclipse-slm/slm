package org.eclipse.slm.resource_management.features.profiler

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.util.*

@Entity
class Profiler(id: UUID? = null) {

    constructor() : this(UUID.randomUUID()) {}

    @Id
    @Column(name = "uuid", length = 36, unique = true, nullable = false)
    var id: UUID = id ?: UUID.randomUUID()

    @Column(name = "name")
    var name: String = ""

    /** Playbook contract (MAJOR.MINOR) the profiler's playbook was written for, see [ProfilerPlaybookContract]. */
    @Column(name = "playbook_contract")
    var playbookContract: String? = null

    /**
     * Events on which the profiler runs by itself on the affected resource, see [ProfilerTrigger]. Unknown values are
     * kept and ignored. Empty: the profiler runs only on request.
     */
    @Column(name = "run_on", columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    var runOn: List<String> = emptyList()

    @Column(name = "action", columnDefinition = "LONGTEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    var action: Action? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Profiler) return false

        if (id != other.id) return false
        if (name != other.name) return false
        if (playbookContract != other.playbookContract) return false
        if (runOn != other.runOn) return false
        return action == other.action
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + (playbookContract?.hashCode() ?: 0)
        result = 31 * result + runOn.hashCode()
        result = 31 * result + (action?.hashCode() ?: 0)
        return result
    }
}
