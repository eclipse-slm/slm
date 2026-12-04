package org.eclipse.slm.ansible_service.api.model;

/** Opaque reference of the caller, returned unchanged in every job event. */
public record JobCorrelation(String type, String id) {
}
