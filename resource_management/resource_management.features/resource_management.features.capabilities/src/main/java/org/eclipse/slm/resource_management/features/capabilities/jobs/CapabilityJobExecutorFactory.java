package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesConsulClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CapabilityJobExecutorFactory {

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient;

    private final int jobTimeoutInMinutes;

    public CapabilityJobExecutorFactory(AnsibleJobSubmitter ansibleJobSubmitter,
                                        SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient,
                                        @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes) {
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.singleHostCapabilitiesConsulClient = singleHostCapabilitiesConsulClient;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
    }

    public CapabilityJobExecutor create(CapabilityJob capabilityJob, CapabilityService capabilityService,
                                        CapabilityJobExecutorListener capabilityJobExecutorListener) {
        var capabilityJobExecutor = new CapabilityJobExecutor(
                this.ansibleJobSubmitter,
                this.singleHostCapabilitiesConsulClient,
                capabilityJob,
                capabilityService,
                this.jobTimeoutInMinutes
        );
        capabilityJobExecutor.addCapabilityJobExecutorListener(capabilityJobExecutorListener);

        return capabilityJobExecutor;
    }

}
