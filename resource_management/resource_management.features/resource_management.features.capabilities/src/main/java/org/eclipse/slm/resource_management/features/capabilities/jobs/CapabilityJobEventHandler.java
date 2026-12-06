package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.SingleHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Completes capability install / uninstall jobs from the job events of the ansible_service (correlation types
 * {@link CapabilityJobExecutor#CORRELATION_TYPE_INSTALL} / {@link CapabilityJobExecutor#CORRELATION_TYPE_UNINSTALL},
 * id = capability job id).
 *
 * <p>Idempotent: only final statuses are processed, an install event only while the capability job is INSTALLING, an
 * uninstall event only while it is UNINSTALLING, and only if the event belongs to the current ansible job of the
 * capability job. The ansible job id is unknown ({@code null}) while the job is submitted and when the outcome of the
 * submission is unknown; then the phase specific correlation type is sufficient. The state transition itself is
 * guarded again by the {@link CapabilityJobExecutorListener} (reload, expected state).
 *
 * <p>On a successful install the {@code artifactData} of the playbook ({@code set_stats}) is applied first:
 * {@code service_meta} is merged into the capability service's custom meta in the DB. Values containing the mask
 * {@value #MASK} are rejected
 * (the ansible_service replaced a secret). {@code service_secrets} is not supported (secrets never travel through
 * {@code artifactData}) and ignored; other keys are ignored as well. If {@code service_meta} contains
 * {@value PrometheusTargetRegistrar#PORT_META_KEY}, the Prometheus target of the resource is registered afterwards; on
 * uninstall it is deregistered (see {@link PrometheusTargetRegistrar}).
 */
@Component
public class CapabilityJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityJobEventHandler.class);

    static final String ARTIFACT_SERVICE_META = "service_meta";
    static final String ARTIFACT_SERVICE_SECRETS = "service_secrets";

    /** Replacement of secrets in data of the ansible_service. */
    static final String MASK = "********";

    private final CapabilityJobJpaRepository capabilityJobJpaRepository;

    private final CapabilityJobExecutorListener capabilityJobExecutorListener;

    private final SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence;

    private final PrometheusTargetRegistrar prometheusTargetRegistrar;

    public CapabilityJobEventHandler(CapabilityJobJpaRepository capabilityJobJpaRepository,
                                     CapabilityJobExecutorListener capabilityJobExecutorListener,
                                     SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence,
                                     PrometheusTargetRegistrar prometheusTargetRegistrar) {
        this.prometheusTargetRegistrar = prometheusTargetRegistrar;
        this.capabilityJobJpaRepository = capabilityJobJpaRepository;
        this.capabilityJobExecutorListener = capabilityJobExecutorListener;
        this.singleHostCapabilityServicePersistence = singleHostCapabilityServicePersistence;
    }

    @Override
    public Set<String> correlationTypes() {
        return Set.of(CapabilityJobExecutor.CORRELATION_TYPE_INSTALL, CapabilityJobExecutor.CORRELATION_TYPE_UNINSTALL);
    }

    @Override
    public void handle(AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status == null || !status.isFinal()) {
            return;
        }
        var phase = phaseOf(event.getCorrelation().type());
        if (phase == null) {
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
        if (state != phase) {
            LOG.debug("Ignoring {} event of ansible job [id='{}'] for capability job [id='{}'] in state {}",
                    event.getCorrelation().type(), event.getJobId(), capabilityJobId, state);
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
            this.deregisterPrometheusTarget(capabilityJob);
            this.capabilityJobExecutorListener.onCapabilityUninstalled(capabilityJob, null);
            return;
        }

        CapabilityService capabilityService = null;
        Map<String, String> serviceMeta;
        try {
            if (event.getArtifactData() != null && event.getArtifactData().containsKey(ARTIFACT_SERVICE_SECRETS)) {
                LOG.warn("Ignoring artifactData key '{}' of ansible job [id='{}']: secrets are not accepted from playbooks",
                        ARTIFACT_SERVICE_SECRETS, event.getJobId());
            }
            serviceMeta = stringMap(event.getArtifactData(), ARTIFACT_SERVICE_META);
            for (var entry : serviceMeta.entrySet()) {
                if (entry.getValue().contains(MASK)) {
                    throw new InvalidArtifactDataException("Invalid artifactData '" + ARTIFACT_SERVICE_META + "': value of '"
                            + entry.getKey() + "' contains a masked secret");
                }
            }
            capabilityService = this.singleHostCapabilityServicePersistence.getCapabilityServiceOfResourceByCapabilityId(
                    capabilityJob.getCapabilityId(), capabilityJob.getResourceId());
            if (!serviceMeta.isEmpty() && capabilityService instanceof SingleHostCapabilityService singleHostCapabilityService) {
                var mergedMeta = new HashMap<>(singleHostCapabilityService.getCustomMeta());
                mergedMeta.putAll(serviceMeta);
                singleHostCapabilityService.setCustomMeta(mergedMeta);
                this.singleHostCapabilityServicePersistence.updateCapabilityService(singleHostCapabilityService);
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

        this.registerPrometheusTarget(capabilityJob, serviceMeta);
        this.capabilityJobExecutorListener.onCapabilityInstalled(capabilityJob, capabilityService);
    }

    /**
     * Best effort: the capability is installed, a missing monitoring target must not fail the job. Declared by the
     * playbook through {@code service_meta.node_exporter_port} (cc-base).
     */
    private void registerPrometheusTarget(CapabilityJob capabilityJob, Map<String, String> serviceMeta) {
        var port = serviceMeta.get(PrometheusTargetRegistrar.PORT_META_KEY);
        if (port == null) {
            return;
        }
        try {
            this.prometheusTargetRegistrar.register(capabilityJob.getResourceId(), capabilityJob.getCapabilityId(), port);
        } catch (RuntimeException e) {
            LOG.warn("Registering the Prometheus target of resource [id='{}'] failed ({})",
                    capabilityJob.getResourceId(), e.getClass().getSimpleName());
        }
    }

    private void deregisterPrometheusTarget(CapabilityJob capabilityJob) {
        try {
            this.prometheusTargetRegistrar.deregister(capabilityJob.getResourceId(), capabilityJob.getCapabilityId());
        } catch (RuntimeException e) {
            LOG.warn("Deregistering the Prometheus target of resource [id='{}'] failed ({})",
                    capabilityJob.getResourceId(), e.getClass().getSimpleName());
        }
    }

    /** The only state in which events of the correlation type are applied; {@code null} for foreign types. */
    private static CapabilityJobState phaseOf(String correlationType) {
        if (CapabilityJobExecutor.CORRELATION_TYPE_INSTALL.equals(correlationType)) {
            return CapabilityJobState.INSTALLING;
        }
        if (CapabilityJobExecutor.CORRELATION_TYPE_UNINSTALL.equals(correlationType)) {
            return CapabilityJobState.UNINSTALLING;
        }
        return null;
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

    /**
     * The value of {@code key} as map of strings; empty if absent. Numbers and booleans are accepted and converted to
     * strings: ansible-core >= 2.19 renders templates natively, so {@code "{{ port }}"} arrives as a number when the
     * variable is one. Nested objects, lists and {@code null} values are rejected.
     */
    static Map<String, String> stringMap(Map<String, Object> artifactData, String key) throws InvalidArtifactDataException {
        if (artifactData == null || artifactData.get(key) == null) {
            return Map.of();
        }
        if (!(artifactData.get(key) instanceof Map<?, ?> map)) {
            throw new InvalidArtifactDataException("Invalid artifactData '" + key + "': expected an object with string values");
        }
        var result = new HashMap<String, String>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name)) {
                throw new InvalidArtifactDataException("Invalid artifactData '" + key + "': expected an object with string values");
            }
            var value = entry.getValue();
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                result.put(name, String.valueOf(value));
            } else {
                throw new InvalidArtifactDataException("Invalid artifactData '" + key + "': expected an object with string values");
            }
        }
        return result;
    }

    static class InvalidArtifactDataException extends Exception {
        InvalidArtifactDataException(String message) {
            super(message);
        }
    }
}
