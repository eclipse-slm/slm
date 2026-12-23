package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

public interface CapabilityJobStateMachineListener {

    void onStateEntry(CapabilityJob firmwareUpdateJob, CapabilityJobState enteredState);

}
