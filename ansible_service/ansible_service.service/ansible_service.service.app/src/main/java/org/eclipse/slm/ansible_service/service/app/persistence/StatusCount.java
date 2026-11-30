package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;

/** Result row of {@link AnsibleJobRepository#countByStatus}. */
public record StatusCount(AnsibleJobStatus status, long count) {
}
