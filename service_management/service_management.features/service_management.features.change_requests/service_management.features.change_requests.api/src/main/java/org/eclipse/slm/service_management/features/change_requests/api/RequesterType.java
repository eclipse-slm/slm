package org.eclipse.slm.service_management.features.change_requests.api;

public enum RequesterType {
    HUMAN,
    /** An identity with the realm role {@code slm-agent}. */
    AGENT,
    /** The SLM itself (e.g. automatic rollback). */
    SYSTEM
}
