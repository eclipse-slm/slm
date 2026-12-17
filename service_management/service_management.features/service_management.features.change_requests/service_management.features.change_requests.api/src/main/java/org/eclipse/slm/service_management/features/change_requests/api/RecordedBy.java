package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Who stated a change or a piece of evidence: the SLM itself (derived from the target, or produced / verified by an
 * SLM job) or the requester (declared, not verified). Approval policies should trust only {@link #SLM}.
 */
public enum RecordedBy {
    SLM,
    REQUESTER
}
