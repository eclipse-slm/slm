package org.eclipse.slm.ansible_service.api.model;

public record HostRecap(int ok, int changed, int failures, int unreachable, int skipped) {
}
