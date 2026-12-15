package org.eclipse.slm.service_management.features.change_requests.api;

public enum ChangeRequestType {
    /** Proposed, approved according to its risk class, then executed. */
    STANDARD,
    /** Executed at once by an administrator without approval ("break glass"); recorded and notified. */
    EMERGENCY,
    /** Recorded by the SLM itself for an operation that needs no approval, e.g. an automatic rollback. */
    SYSTEM
}
