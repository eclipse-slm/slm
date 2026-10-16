package org.eclipse.slm.ansible_service.service.app.security;

/**
 * Identity a job runs with. {@code subject} and {@code issuer} (normalised, without trailing "/") identify the owner
 * across tenants. bearerToken is only held in memory, never persisted.
 */
public record JobIdentity(String subject, String issuer, String bearerToken, boolean system) {

    /** Never prints the bearer token. */
    @Override
    public String toString() {
        return "JobIdentity[subject=" + subject + ", issuer=" + issuer + ", bearerToken=****, system=" + system + "]";
    }
}
