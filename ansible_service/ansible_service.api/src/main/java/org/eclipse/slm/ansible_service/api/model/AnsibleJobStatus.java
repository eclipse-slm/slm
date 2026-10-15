package org.eclipse.slm.ansible_service.api.model;

public enum AnsibleJobStatus {
    PENDING, PREPARING, RUNNING, SUCCESSFUL, FAILED, CANCELED, TIMED_OUT;

    public boolean isFinal() {
        return this == SUCCESSFUL || this == FAILED || this == CANCELED || this == TIMED_OUT;
    }
}
