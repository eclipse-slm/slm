package org.eclipse.slm.ansible_service.service.app.security;

/** Identity a job runs with. bearerToken is only held in memory, never persisted. */
public record JobIdentity(String subject, String bearerToken, boolean system) {

    /** Never prints the bearer token. */
    @Override
    public String toString() {
        return "JobIdentity[subject=" + subject + ", bearerToken=****, system=" + system + "]";
    }
}
