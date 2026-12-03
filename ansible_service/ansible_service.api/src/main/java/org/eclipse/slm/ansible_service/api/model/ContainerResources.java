package org.eclipse.slm.ansible_service.api.model;

/** Resource limits of a job container. Null values fall back to the configured defaults. */
public record ContainerResources(Double cpus, Long memoryMb) {
}
