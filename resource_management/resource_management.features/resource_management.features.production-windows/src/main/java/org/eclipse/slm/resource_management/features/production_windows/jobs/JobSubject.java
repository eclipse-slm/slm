package org.eclipse.slm.resource_management.features.production_windows.jobs;

/**
 * What a job changes, shown to the approvers of its change request. No secrets.
 *
 * @param name e.g. the capability, cluster or firmware
 */
public record JobSubject(String name, String fromVersion, String toVersion) {

    public static JobSubject of(String name) {
        return new JobSubject(name, null, null);
    }
}
