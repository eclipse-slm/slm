package org.eclipse.slm.service_management.features.service_deployment.api.gates

import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.util.*

/**
 * Production window of a target, as a reusable profile: a service job (deploy, update, rollback, undeploy) on a
 * resource with this profile starts only while the window is open, otherwise it waits (see [GatedServiceJob]).
 *
 * The window is open when
 * - the production calendar of the resource (IDTA 02067 "Production Calendar" submodel in its AAS, or the calendar it
 *   inherits from) has a period of one of the [windowVariables] at this moment, or, with [nonProductionTime], no
 *   production event; skipped if neither is set,
 * - at least [minRemainingWindowMinutes] of that period are left,
 * - and all [conditions] (values of AAS properties of the resource, e.g. an operating state written by an MES
 *   adapter or a driver) are met.
 *
 * Who writes the calendar and the properties (MES adapter, driver, the SLM UI) is not the concern of the profile.
 * Anything that cannot be read or evaluated keeps the window closed (fail closed).
 */
@Entity
@Table(name = "job_gate_profile")
class JobGateProfile(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    @Column(nullable = false)
    var name: String = ""

    @Column(length = 2000)
    var description: String? = null

    /** Semantic id of the calendar submodel of the resource. */
    @Column(nullable = false)
    var calendarSemanticId: String = PRODUCTION_CALENDAR_SEMANTIC_ID

    /**
     * Period properties of the calendar's events that count as window, e.g. X-MAINTENANCE (IDTA 02067) or a
     * company extension such as X-CHANGE-WINDOW. Empty (and no [nonProductionTime]): the calendar is not used.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var windowVariables: List<String> = listOf(X_MAINTENANCE)

    /** Time outside every production event (VEVENT) of the calendar counts as window as well. */
    var nonProductionTime: Boolean = false

    /** A window must be open for at least this long from now; a job does not start just before it closes. */
    var minRemainingWindowMinutes: Int = 0

    /** The calendar counts as missing (window closed) if its submodel was not updated within this time (null: no limit). */
    var maxCalendarAgeMinutes: Int? = null

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var conditions: List<GateCondition> = ArrayList()

    /** A job that waits longer than this does not start (state TIMED_OUT). */
    var timeoutMinutes: Int = 24 * 60

    /** How often a waiting job is evaluated. */
    var pollIntervalSeconds: Int = 60

    companion object {
        const val PRODUCTION_CALENDAR_SEMANTIC_ID = "https://admin-shell.io/idta/SubmodelTemplate/ProductionCalendar/1/0"
        const val X_MAINTENANCE = "X-MAINTENANCE"
    }
}
