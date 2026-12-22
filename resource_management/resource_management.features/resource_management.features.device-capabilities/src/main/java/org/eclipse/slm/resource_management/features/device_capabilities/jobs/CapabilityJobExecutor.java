package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Starts the INSTALL / UNINSTALL action of a capability as job of the ansible_service. The result arrives
 * asynchronously as job event (correlation {@link #CORRELATION_TYPE_INSTALL} / {@link #CORRELATION_TYPE_UNINSTALL} +
 * capability job id) and is processed by {@link CapabilityJobEventHandler}.
 *
 * <p>The executor only changes the given {@link CapabilityJob} object ({@code ansibleJobId}, log messages); it runs in
 * the entry action of the INSTALLING / UNINSTALLING state, and the caller persists these changes.
 */
public class CapabilityJobExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityJobExecutor.class);

    /** Correlation type of install jobs; the correlation id is the capability job id. */
    public static final String CORRELATION_TYPE_INSTALL = "CAPABILITY_INSTALL";

    /** Correlation type of uninstall jobs; the correlation id is the capability job id. */
    public static final String CORRELATION_TYPE_UNINSTALL = "CAPABILITY_UNINSTALL";

    static final String OUTCOME_UNKNOWN_MESSAGE = "Outcome unknown, waiting for job event";

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final DeviceCapabilityServicePersistence deviceCapabilityServicePersistence;

    private final List<CapabilityJobExecutorListener> capabilityJobExecutorListeners = new ArrayList<>();

    private final CapabilityJob capabilityJob;

    private final CapabilityService capabilityService;

    private final int jobTimeoutInMinutes;

    private final ResourceCertificateIssuer resourceCertificateIssuer;

    private final ResourceClientCredentialsIssuer resourceClientCredentialsIssuer;

    public CapabilityJobExecutor(AnsibleJobSubmitter ansibleJobSubmitter,
                                 DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
                                 @NonNull CapabilityJob capabilityJob,
                                 @NonNull CapabilityService capabilityService,
                                 int jobTimeoutInMinutes,
                                 ResourceCertificateIssuer resourceCertificateIssuer,
                                 ResourceClientCredentialsIssuer resourceClientCredentialsIssuer) {
        this.resourceCertificateIssuer = resourceCertificateIssuer;
        this.resourceClientCredentialsIssuer = resourceClientCredentialsIssuer;
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.deviceCapabilityServicePersistence = deviceCapabilityServicePersistence;
        this.capabilityJob = capabilityJob;
        this.capabilityService = capabilityService;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
    }

    private TargetRuntimeService targetRuntimeService;

    /** Optional: without it the action runs with its own image. */
    public void setTargetRuntimeService(TargetRuntimeService targetRuntimeService) {
        this.targetRuntimeService = targetRuntimeService;
    }

    public void addCapabilityJobExecutorListener(CapabilityJobExecutorListener listener) {
        this.capabilityJobExecutorListeners.add(listener);
    }

    /**
     * Submits the INSTALL action of the capability for the resource of the capability job.
     *
     * @throws CapabilityJobRuntimeException if the capability has no INSTALL action of type {@link AnsibleAction} or
     *                                       no user token is available
     */
    public void installCapabilityOnResource(JwtAuthenticationToken jwtAuthenticationToken) {
        var action = this.ansibleAction(ActionType.INSTALL);
        var userToken = this.userToken(jwtAuthenticationToken);
        this.submit(ActionType.INSTALL, action, userToken, jwtAuthenticationToken);
    }

    /**
     * Sets the capability service to UNINSTALL and submits the UNINSTALL action. Managed capabilities start no job.
     *
     * @throws CapabilityJobRuntimeException if the capability has no UNINSTALL action of type {@link AnsibleAction} or
     *                                       no user token is available
     */
    public void uninstallCapabilityFromResource(JwtAuthenticationToken jwtAuthenticationToken) {
        var capability = this.capabilityService.getCapability();
        var resourceId = this.capabilityJob.getResourceId();
        if (this.capabilityService.getManaged()) {
            LOG.warn("Uninstalling capability [id='{}'] from resource [id='{}'] is not possible, because the capability "
                    + "is managed externally.", capability.getId(), resourceId);
            return;
        }

        var action = this.ansibleAction(ActionType.UNINSTALL);
        var userToken = this.userToken(jwtAuthenticationToken);

        this.capabilityService.setStatus(CapabilityServiceStatus.UNINSTALL);
        if (this.capabilityService instanceof DeviceCapabilityService deviceCapabilityService) {
            this.deviceCapabilityServicePersistence.updateCapabilityService(deviceCapabilityService);
        }

        this.submit(ActionType.UNINSTALL, action, userToken, jwtAuthenticationToken);
    }

    private void submit(ActionType actionType, AnsibleAction action, String userToken,
                        JwtAuthenticationToken jwtAuthenticationToken) {
        var image = action.getImage();
        if (this.targetRuntimeService != null) {
            // checked when the job was requested; checked again here in case the target runtime changed meanwhile
            var selection = this.targetRuntimeService.select(action.getImage(), action.getImages(),
                    List.of(this.capabilityJob.getResourceId()));
            if (!selection.isRunnable()) {
                LOG.warn("Capability job [id='{}']: {}", this.capabilityJob.getId(), selection.message());
                this.notifyError(actionType + " cannot run on the resource: " + selection.message());
                return;
            }
            image = selection.image();
        }
        var actionDto = action.toDto(this.jobTimeoutInMinutes, image);
        var correlationType = actionType == ActionType.UNINSTALL ? CORRELATION_TYPE_UNINSTALL : CORRELATION_TYPE_INSTALL;
        var correlation = new JobCorrelation(correlationType, this.capabilityJob.getId().toString());

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_id", this.capabilityJob.getResourceId().toString());
        vars.put("service_name", this.capabilityService.getServiceName());
        vars.put("supported_connection_types", actionDto.connectionTypes().stream().sorted().toList());

        Map<String, String> secretVars = new HashMap<>();
        if (actionType == ActionType.INSTALL && action.getIssueResourceCertificate()) {
            try {
                if (this.resourceCertificateIssuer == null) {
                    throw new IllegalStateException("No certificate issuer available");
                }
                secretVars.putAll(this.resourceCertificateIssuer.issueSecretVars(this.capabilityJob.getResourceId(), jwtAuthenticationToken));
            } catch (RuntimeException ex) {
                // only the class name: the exception may carry Vault response data
                LOG.warn("Capability job [id='{}']: certificate for resource [id='{}'] could not be issued: {}",
                        this.capabilityJob.getId(), this.capabilityJob.getResourceId(), ex.getClass().getSimpleName());
                this.notifyError("Failed to issue the certificate of the resource");
                return;
            }
        }
        if (actionType == ActionType.INSTALL && action.getIssueResourceClientCredentials()) {
            try {
                if (this.resourceClientCredentialsIssuer == null) {
                    throw new IllegalStateException("No client credentials issuer available");
                }
                secretVars.putAll(this.resourceClientCredentialsIssuer.issueSecretVars(this.capabilityJob.getResourceId()));
            } catch (RuntimeException ex) {
                // only the class name: the exception may carry Keycloak response data
                LOG.warn("Capability job [id='{}']: Keycloak client credentials for resource [id='{}'] could not be "
                        + "issued: {}", this.capabilityJob.getId(), this.capabilityJob.getResourceId(),
                        ex.getClass().getSimpleName());
                this.notifyError("Failed to issue the Keycloak client credentials of the resource");
                return;
            }
        }

        try {
            // Capability secrets are not sent: the ansible_service reads the service meta and the capability secrets
            // from Vault itself (written in CapabilityJobServiceImpl.initCapabilityJob).
            var onBehalfOf = DelayedJobToken.onBehalfOf(jwtAuthenticationToken);
            var ansibleJob = onBehalfOf == null
                    ? this.ansibleJobSubmitter.submit(userToken, actionDto, this.capabilityJob.getResourceId(),
                            this.capabilityService.getServiceName(), vars, secretVars, correlation)
                    : this.ansibleJobSubmitter.submitToTargets(userToken, actionDto,
                            List.of(new AnsibleJobTargetDTO(this.capabilityJob.getResourceId(), null)),
                            this.capabilityService.getServiceName(), vars, secretVars, correlation, null, onBehalfOf);
            this.capabilityJob.setAnsibleJobId(ansibleJob.id());
            LOG.info("Started ansible job [id='{}'] for {} of capability job [id='{}']", ansibleJob.id(), actionType,
                    this.capabilityJob.getId());
        } catch (AnsibleJobRejectedException e) {
            if (e.isOutcomeUnknown()) {
                // The job may exist: never re-submit. A job event or the stale job check decides.
                this.capabilityJob.setAnsibleJobId(null);
                this.capabilityJob.addLogMessage(actionType + ": " + e.getMessage() + ". " + OUTCOME_UNKNOWN_MESSAGE);
                LOG.warn("Capability job [id='{}']: {}. {}", this.capabilityJob.getId(), e.getMessage(), OUTCOME_UNKNOWN_MESSAGE);
                return;
            }
            LOG.warn("Capability job [id='{}']: {}", this.capabilityJob.getId(), e.getMessage());
            var error = new CapabilityJobRuntimeException(this.capabilityJob.getId(),
                    "Failed to start " + actionType + " job: " + e.getMessage());
            for (var listener : this.capabilityJobExecutorListeners) {
                listener.onError(this.capabilityJob, this.capabilityService, error);
            }
        }
    }

    private void notifyError(String message) {
        var error = new CapabilityJobRuntimeException(this.capabilityJob.getId(), message);
        for (var listener : this.capabilityJobExecutorListeners) {
            listener.onError(this.capabilityJob, this.capabilityService, error);
        }
    }

    private AnsibleAction ansibleAction(ActionType actionType) {
        var capability = this.capabilityService.getCapability();
        var action = capability.getActions().get(actionType);
        if (action == null) {
            throw new CapabilityJobRuntimeException(this.capabilityJob.getId(),
                    "Capability [id='" + capability.getId() + "'] has no " + actionType + " action");
        }
        if (!(action instanceof AnsibleAction ansibleAction)) {
            throw new CapabilityJobRuntimeException(this.capabilityJob.getId(),
                    "Capability action type [type='" + action.getClass().getSimpleName() + "'] not supported, "
                            + "expected " + AnsibleAction.class.getSimpleName());
        }
        return ansibleAction;
    }

    private String userToken(JwtAuthenticationToken jwtAuthenticationToken) {
        if (jwtAuthenticationToken == null) {
            throw new CapabilityJobRuntimeException(this.capabilityJob.getId(),
                    "No user token available to start the job");
        }
        return KeycloakTokenUtil.getToken(jwtAuthenticationToken);
    }
}
