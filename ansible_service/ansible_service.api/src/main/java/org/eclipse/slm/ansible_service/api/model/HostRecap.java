package org.eclipse.slm.ansible_service.api.model;

/** Per-host counters of the Ansible play recap ({@code playbook_on_stats}). */
public record HostRecap(int ok, int changed, int failures, int unreachable, int skipped, int rescued, int ignored) {
}
