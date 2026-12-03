package org.eclipse.slm.ansible_service.service.app.persistence;

import java.time.Instant;

/** Result row of {@link AnsibleJobRepository#findImageUsage}. */
public record ImageUsage(String image, Instant lastUsedAt, long jobs) {
}
