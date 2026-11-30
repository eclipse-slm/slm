package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilityServicePersistence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CapabilityJobExecutorFactory {

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence;

    private final int jobTimeoutInMinutes;

    private final ResourceCertificateIssuer resourceCertificateIssuer;

    /** Without certificate issuing: actions with {@code issueResourceCertificate} fail. */
    public CapabilityJobExecutorFactory(AnsibleJobSubmitter ansibleJobSubmitter,
                                        SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence,
                                        int jobTimeoutInMinutes) {
        this(ansibleJobSubmitter, singleHostCapabilityServicePersistence, jobTimeoutInMinutes, null);
    }

    @Autowired
    public CapabilityJobExecutorFactory(AnsibleJobSubmitter ansibleJobSubmitter,
                                        SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence,
                                        @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes,
                                        ResourceCertificateIssuer resourceCertificateIssuer) {
        this.resourceCertificateIssuer = resourceCertificateIssuer;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.singleHostCapabilityServicePersistence = singleHostCapabilityServicePersistence;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
    }

    public CapabilityJobExecutor create(CapabilityJob capabilityJob, CapabilityService capabilityService,
                                        CapabilityJobExecutorListener capabilityJobExecutorListener) {
        var capabilityJobExecutor = new CapabilityJobExecutor(
                this.ansibleJobSubmitter,
                this.singleHostCapabilityServicePersistence,
                capabilityJob,
                capabilityService,
                this.jobTimeoutInMinutes,
                this.resourceCertificateIssuer
        );
        capabilityJobExecutor.addCapabilityJobExecutorListener(capabilityJobExecutorListener);

        return capabilityJobExecutor;
    }

}
