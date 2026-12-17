package org.eclipse.slm.service_management.features.service_deployment.api.auditevents

/** Whether a stored device audit event is in the change log (provenance) of its service instance. */
enum class DeviceAuditEventChangeLogStatus {
    /**
     * Not appended yet (no change log available or the append failed); retried by a scheduled job with backoff, at
     * most `change-log-max-attempts` times.
     */
    PENDING,
    /** Appended to the change log. */
    RECORDED,
    /** The change log holds another entry with the same entry id; not retried. */
    CONFLICT,
    /** The change log refused the entry (e.g. a reserved action); not retried. */
    REJECTED,
    /** Dead letter: the append failed `change-log-max-attempts` times; not retried automatically. */
    FAILED
}
