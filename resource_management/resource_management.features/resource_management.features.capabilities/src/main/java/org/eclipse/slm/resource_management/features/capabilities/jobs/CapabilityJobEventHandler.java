package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesVaultClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Completes capability install / uninstall jobs from the job events of the ansible_service (correlation type
 * {@link CapabilityJobExecutor#CORRELATION_TYPE}, id = capability job id).
 *
 * <p>Idempotent: only final statuses are processed, and only while the capability job is INSTALLING / UNINSTALLING
 * and the event belongs to its current ansible job. On a successful install the {@code artifactData} of the playbook
 * ({@code set_stats}) is applied first: {@code service_meta} is merged into the Consul service meta,
 * {@code service_secrets} into the Vault secrets of the capability service. Other keys are ignored.
 */
@Component
public class CapabilityJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityJobEventHandler.class);

    static final String ARTIFACT_SERVICE_META = "service_meta";
    static final String ARTIFACT_SERVICE_SECRETS = "service_secrets";

    private final CapabilityJobJpaRepository capabilityJobJpaRepository;

    private final CapabilityJobExecutorListener capabilityJobExecutorListener;

    private final SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient;

    private final SingleHostCapabilitiesVaultClient singleHostCapabilitiesVaultClient;

    public CapabilityJobEventHandler(CapabilityJobJpaRepository capabilityJobJpaRepository,
                                     CapabilityJobExecutorListener capabilityJobExecutorListener,
                                     SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient,
                                     SingleHostCapabilitiesVaultClient singleHostCapabilitiesVaultClient) {
        this.capabilityJobJpaRepository = capabilityJobJpaRepository;
        this.capabilityJobExecutorListener = capabilityJobExecutorListener;
        this.singleHostCapabilitiesConsulClient = singleHostCapabilitiesConsulClient;
        this.singleHostCapabilitiesVaultClient = singleHostCapabilitiesVaultClient;
    }

    @Override
    public Set<String> correlationTypes() {
        return Set.of(CapabilityJobExecutor.CORRELATION_TYPE);
    }

    @Override
    public void handle(AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status == null || !status.isFinal()) {
            return;
        }
        UUID capabilityJobId;
        try {
            capabilityJobId = UUID.fromString(event.getCorrelation().id());
        } catch (RuntimeException e) {
            LOG.warn("Ignoring ansible job event of job [id='{}'] with invalid capability job id", event.getJobId());
            return;
        }
        var optionalCapabilityJob = this.capabilityJobJpaRepository.findById(capabilityJobId);
        if (optionalCapabilityJob.isEmpty()) {
            LOG.warn("Ignoring ansible job event of job [id='{}'] for unknown capability job [id='{}']",
                    event.getJobId(), capabilityJobId);
            return;
        }
        var capabilityJob = optionalCapabilityJob.get();
        var state = capabilityJob.getState();
        if (state != CapabilityJobState.INSTALLING && state != CapabilityJobState.UNINSTALLING) {
            LOG.debug("Ignoring ansible job event of job [id='{}'] for capability job [id='{}'] in state {}",
                    event.getJobId(), capabilityJobId, state);
            return;
        }
        if (capabilityJob.getAnsibleJobId() != null && !capabilityJob.getAnsibleJobId().equals(event.getJobId())) {
            LOG.debug("Ignoring ansible job event of job [id='{}'], capability job [id='{}'] waits for job [id='{}']",
                    event.getJobId(), capabilityJobId, capabilityJob.getAnsibleJobId());
            return;
        }

        if (status != AnsibleJobStatus.SUCCESSFUL) {
            this.capabilityJobExecutorListener.onError(capabilityJob, null,
                    new CapabilityJobRuntimeException(capabilityJobId, failureMessage(event)));
            return;
        }

        if (state == CapabilityJobState.UNINSTALLING) {
            this.capabilityJobExecutorListener.onCapabilityUninstalled(capabilityJob, null);
            return;
        }

        CapabilityService capabilityService = null;
        try {
            var serviceMeta = stringMap(event.getArtifactData(), ARTIFACT_SERVICE_META);
            var serviceSecrets = stringMap(event.getArtifactData(), ARTIFACT_SERVICE_SECRETS);
            capabilityService = this.singleHostCapabilitiesConsulClient.getCapabilityServiceOfResourceByCapabilityId(
                    capabilityJob.getCapabilityId(), capabilityJob.getResourceId());
            if (!serviceMeta.isEmpty()) {
                this.singleHostCapabilitiesConsulClient.mergeCapabilityServiceMeta(
                        capabilityJob.getResourceId(), capabilityJob.getCapabilityId(), serviceMeta);
            }
            if (!serviceSecrets.isEmpty()) {
                this.singleHostCapabilitiesVaultClient.mergeSingleHostCapabilityServiceSecrets(
                        capabilityService.getServiceId(), serviceSecrets);
            }
        } catch (InvalidArtifactDataException e) {
            this.capabilityJobExecutorListener.onError(capabilityJob, capabilityService,
                    new CapabilityJobRuntimeException(capabilityJobId, e.getMessage()));
            return;
        } catch (RuntimeException e) {
            LOG.error("Applying the result of ansible job [id='{}'] to capability job [id='{}'] failed ({})",
                    event.getJobId(), capabilityJobId, e.getClass().getSimpleName());
            this.capabilityJobExecutorListener.onError(capabilityJob, capabilityService,
                    new CapabilityJobRuntimeException(capabilityJobId, "Applying the artifactData of ansible job ["
                            + event.getJobId() + "] failed (" + e.getClass().getSimpleName() + ")"));
            return;
        }

        this.capabilityJobExecutorListener.onCapabilityInstalled(capabilityJob, capabilityService);
    }

    /** Status, error code and (already masked) error message of the event. */
    private static String failureMessage(AnsibleJobEventMessage event) {
        var message = new StringBuilder("Ansible job [id='").append(event.getJobId()).append("'] finished with status ")
                .append(event.getStatus());
        if (event.getErrorCode() != null) {
            message.append(" (").append(event.getErrorCode()).append(")");
        }
        if (event.getErrorMessage() != null && !event.getErrorMessage().isBlank()) {
            message.append(": ").append(event.getErrorMessage());
        }
        return message.toString();
    }

    /** The value of {@code key} as map of strings; empty if absent. */
    static Map<String, String> stringMap(Map<String, Object> artifactData, String key) throws InvalidArtifactDataException {
        if (artifactData == null || artifactData.get(key) == null) {
            return Map.of();
        }
        if (!(artifactData.get(key) instanceof Map<?, ?> map)) {
            throw new InvalidArtifactDataException("Invalid artifactData '" + key + "': expected an object with string values");
        }
        var result = new HashMap<String, String>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof String value)) {
                throw new InvalidArtifactDataException("Invalid artifactData '" + key + "': expected an object with string values");
            }
            result.put(name, value);
        }
        return result;
    }

    static class InvalidArtifactDataException extends Exception {
        InvalidArtifactDataException(String message) {
            super(message);
        }
    }
}
