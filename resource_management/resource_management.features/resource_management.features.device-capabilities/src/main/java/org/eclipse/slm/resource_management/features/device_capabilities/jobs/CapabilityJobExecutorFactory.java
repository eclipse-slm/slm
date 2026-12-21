package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CapabilityJobExecutorFactory {

    private TargetRuntimeService targetRuntimeService;

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final DeviceCapabilityServicePersistence deviceCapabilityServicePersistence;

    private final int jobTimeoutInMinutes;

    private final ResourceCertificateIssuer resourceCertificateIssuer;

    private final ResourceClientCredentialsIssuer resourceClientCredentialsIssuer;

    /**
     * Without certificate and client credentials issuing: actions with {@code issueResourceCertificate} or
     * {@code issueResourceClientCredentials} fail.
     */
    public CapabilityJobExecutorFactory(AnsibleJobSubmitter ansibleJobSubmitter,
                                        DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
                                        int jobTimeoutInMinutes) {
        this(ansibleJobSubmitter, deviceCapabilityServicePersistence, jobTimeoutInMinutes, null, null);
    }

    @Autowired
    public CapabilityJobExecutorFactory(AnsibleJobSubmitter ansibleJobSubmitter,
                                        DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
                                        @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes,
                                        ResourceCertificateIssuer resourceCertificateIssuer,
                                        ResourceClientCredentialsIssuer resourceClientCredentialsIssuer) {
        this.resourceCertificateIssuer = resourceCertificateIssuer;
        this.resourceClientCredentialsIssuer = resourceClientCredentialsIssuer;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.deviceCapabilityServicePersistence = deviceCapabilityServicePersistence;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
    }

    /** Optional: without it (e.g. in unit tests) actions run with their own image. */
    @Autowired(required = false)
    public void setTargetRuntimeService(TargetRuntimeService targetRuntimeService) {
        this.targetRuntimeService = targetRuntimeService;
    }

    public CapabilityJobExecutor create(CapabilityJob capabilityJob, CapabilityService capabilityService,
                                        CapabilityJobExecutorListener capabilityJobExecutorListener) {
        var capabilityJobExecutor = new CapabilityJobExecutor(
                this.ansibleJobSubmitter,
                this.deviceCapabilityServicePersistence,
                capabilityJob,
                capabilityService,
                this.jobTimeoutInMinutes,
                this.resourceCertificateIssuer,
                this.resourceClientCredentialsIssuer
        );
        capabilityJobExecutor.setTargetRuntimeService(this.targetRuntimeService);
        capabilityJobExecutor.addCapabilityJobExecutorListener(capabilityJobExecutorListener);

        return capabilityJobExecutor;
    }

}
