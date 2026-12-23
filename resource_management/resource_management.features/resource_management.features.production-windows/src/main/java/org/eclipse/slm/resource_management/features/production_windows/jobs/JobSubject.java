package org.eclipse.slm.resource_management.features.production_windows.jobs;

/**
 * What a job changes, shown to the approvers of its change request. No secrets.
 *
 * @param name for people, e.g. the name of the capability, cluster or firmware
 * @param id   the same as id, may be null
 */
public record JobSubject(String name, String id, String fromVersion, String toVersion) {

    public static JobSubject of(String name, String id) {
        return new JobSubject(name, id, null, null);
    }
}
