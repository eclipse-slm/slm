package org.eclipse.slm.resource_management.common.aas;

/** Resources without AAS got theirs after the start (e.g. because the AAS server lost its data). */
public record ResourceShellsCreatedEvent(int count) {
}
