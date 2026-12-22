package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.springframework.http.HttpStatus;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.client.exceptions.VaultKvSecretsNotFoundException;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.cluster_capabilities.KubernetesKubeConfig;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterRequiredType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.StringReader;
import java.util.*;

/**
 * Creates clusters. The INSTALL action runs as job of the ansible_service (correlation
 * {@link ClusterJob#CORRELATION_TYPE_CREATE}); {@link ClusterJobEventHandler} calls {@link #completeInstall} with the
 * secret outputs of a successful job (kubeconfig).
 */
@Component
public class ClusterCreateFunctions extends AbstractClusterFunctions {

    private final static Logger LOG = LoggerFactory.getLogger(ClusterCreateFunctions.class);

    /** Vault secrets engine of the cluster secrets, also the engine of the secretOutputPath of the INSTALL job. */
    static final String VAULT_ENGINE = "resources";

    /**
     * Name of the kubeconfig in the {@code slm_secret_outputs} the INSTALL playbook returns (written by the
     * ansible_service to Vault {@code resources/<clusterId>}).
     */
    static final String SECRET_OUTPUT_KUBE_CONF = "kube_conf";

    private final ClusterJobRegistry clusterJobRegistry;


    public ClusterCreateFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            ClusterCapabilityServicePersistence clusterCapabilityServicePersistence,
            ResourceJpaRepository resourceJpaRepository,
            AccessControlService accessControlService,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                clusterCapabilityServicePersistence,
                resourceJpaRepository,
                accessControlService,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
    }

    /**
     * Submits the INSTALL action of the cluster capability, unless the install is skipped.
     *
     * @throws ResponseStatusException if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public ClusterJob startInstallAction(
            ClusterCapabilityService clusterCapabilityService,
            JwtAuthenticationToken jwtAuthenticationToken,
            ClusterCreateRequest clusterCreateRequest
    ) {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_CREATE, clusterCapabilityService,
                DelayedJobToken.userIdOf(jwtAuthenticationToken));
        clusterJob.setClusterCreateRequest(clusterCreateRequest);

        if(clusterCreateRequest.getSkipInstall()) {
            return clusterJob;
        }

        var capability = clusterCapabilityService.getCapability();
        var capabilityAction = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);

        var vars = new HashMap<String, Object>();
        vars.put("resource_id", clusterCapabilityService.getServiceId().toString());
        vars.put("service_name", clusterCapabilityService.getServiceName());

        // The cluster members are the hosts of the job; the kubeconfig the playbook returns as slm_secret_outputs
        // (key kube_conf) is written to Vault resources/<clusterId> by the ansible_service
        this.clusterJobRegistry.submit(clusterJob, jwtAuthenticationToken, capabilityAction,
                ClusterTargets.ofMembers(clusterCapabilityService), vars, secretOutputPath(clusterCapabilityService));

        return clusterJob;
    }

    /** Vault location the INSTALL job writes its secret outputs to: {@code resources/<clusterId>}. */
    static String secretOutputPath(ClusterCapabilityService clusterCapabilityService) {
        return VAULT_ENGINE + "/" + clusterCapabilityService.getServiceId();
    }

    /** Name of the Vault policy for the secrets of the cluster, assigned to the Vault group of its owner group. */
    static String secretsPolicyName(UUID clusterId) {
        return "policy_resource_" + clusterId;
    }

    /** Rule of {@link #secretsPolicyName}: the INSTALL job writes the secret outputs with the token of the user. */
    static String secretsPolicyRule(UUID clusterId) {
        return "path \"" + VAULT_ENGINE + "/data/" + clusterId + "*\" { capabilities = [\"create\", \"update\", \"read\", \"list\"] }";
    }

    /**
     * Gives the owner group of the cluster read and write access to the secrets of the cluster in Vault, like the
     * secrets of resources ({@code ResourcesVaultClient#initResourceKV}). The Vault login of a user maps the groups
     * claim of the token (e.g. {@code /users/<id>}) to the Vault groups, so the token of the create request is
     * enough: the INSTALL job writes the kubeconfig with it.
     *
     * @throws ResponseStatusException 422 if the owner group has no Vault group
     */
    void grantOwnerGroupAccessToClusterSecrets(UUID clusterId, String fullPathOwnerGroupId) {
        var policyName = secretsPolicyName(clusterId);
        this.vaultAdminClient.acl().createOrUpdatePolicy(policyName, secretsPolicyRule(clusterId));
        try {
            this.vaultAdminClient.acl().addPolicyToGroup(fullPathOwnerGroupId, policyName);
        } catch (VaultGroupNotFoundException e) {
            this.vaultAdminClient.acl().deletePolicy(policyName);
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Owner group '" + fullPathOwnerGroupId + "' has no Vault group");
        }
        LOG.info("Vault policy '{}' assigned to owner group '{}'", policyName, fullPathOwnerGroupId);
    }

    public ClusterJob create(
            ClusterCapabilityService clusterCapabilityService,
            JwtAuthenticationToken jwtAuthenticationToken,
            ClusterCreateRequest clusterCreateRequest
    ) {
        // Access to the secrets of the cluster (e.g. the kubeconfig) before anything is stored: fails if the owner
        // group has no Vault group
        this.grantOwnerGroupAccessToClusterSecrets(clusterCapabilityService.getServiceId(),
                clusterCreateRequest.getFullPathOwnerGroupId());

        clusterCapabilityService.setStatus(CapabilityServiceStatus.INSTALL);
        this.clusterCapabilityServicePersistence.save(
                clusterCapabilityService,
                clusterCreateRequest.getFullPathOwnerGroupId()
        );

        // initialize vault kv engine
        this.vaultAdminClient.kv(VAULT_ENGINE).addSecretsToKvEngine(
                clusterCapabilityService.getServiceId().toString(),
                new HashMap<>()
        );
        LOG.info("Vault KV engine initialised");

        ClusterJob clusterJob;
        try {
            clusterJob = this.startInstallAction(
                    clusterCapabilityService,
                    jwtAuthenticationToken,
                    clusterCreateRequest
            );
        } catch (RuntimeException e) {
            // The INSTALL job was not started: rejected by the ansible_service (e.g. SECRET_ACCESS_DENIED: the user
            // cannot read the credentials of a member), or a member is not profiled yet or no image of the action fits
            // all members (TargetRuntimeMismatchException). Nothing was installed, but the cluster is stored: without FAILED it would stay
            // in INSTALL and could neither be deleted (the UNINSTALL job is rejected the same way) nor force deleted.
            clusterCapabilityService.setStatus(CapabilityServiceStatus.FAILED);
            this.clusterCapabilityServicePersistence.update(clusterCapabilityService);
            throw e;
        }

        if (clusterCreateRequest.getSkipInstall()) {
            this.processSuccessfulClusterInstall(clusterJob.getUserUuid(), clusterCapabilityService, clusterCreateRequest);
        }

        return clusterJob;
    }

    /**
     * Completes the create operation after its INSTALL job succeeded. The kubeconfig is no job result any more: the
     * playbook returns it as {@code slm_secret_outputs: {kube_conf: ...}} and the ansible_service has written it to
     * Vault {@code resources/<id>} (see {@link #secretOutputPath}) before the job event. It is stored there under the
     * name {@value #SECRET_OUTPUT_KUBE_CONF}; if the INSTALL config parameter of type KUBE_CONF has another name, the
     * secret is copied to that name (other secrets are kept), as the consumers read it by the parameter name. A
     * missing kubeconfig is only logged: not every cluster type has one.
     */
    public void completeInstall(ClusterJob clusterJob) {
        var clusterCapabilityService = clusterJob.getClusterCapabilityService();
        this.provideKubeConfFromSecretOutput(clusterCapabilityService);

        this.processSuccessfulClusterInstall(clusterJob.getUserUuid(), clusterCapabilityService,
                clusterJob.getClusterCreateRequest());
    }

    private void provideKubeConfFromSecretOutput(ClusterCapabilityService clusterCapabilityService) {
        var kvPath = clusterCapabilityService.getServiceId().toString();
        var parameterName = clusterCapabilityService.getCapability().getActions().get(ActionType.INSTALL)
                .getConfigParameters().stream()
                .filter(p -> p.getValueType() == ActionConfigParameterValueType.KUBE_CONF)
                .map(ActionConfigParameter::getName)
                .findFirst();
        var resourcesKv = this.vaultAdminClient.kv(VAULT_ENGINE);
        var secrets = new HashMap<String, String>();
        resourcesKv.getSecretsOfPath(kvPath).ifPresent(existing -> secrets.putAll(existing.getData()));
        var kubeConf = secrets.get(SECRET_OUTPUT_KUBE_CONF);
        if (kubeConf == null || kubeConf.isBlank()) {
            if (parameterName.isPresent() && !secrets.containsKey(parameterName.get())) {
                LOG.warn("Create of cluster [id='{}']: the job returned no secret output '{}', Vault has no kubeconfig",
                        kvPath, SECRET_OUTPUT_KUBE_CONF);
            }
            return;
        }
        if (parameterName.isPresent() && !parameterName.get().equals(SECRET_OUTPUT_KUBE_CONF)) {
            secrets.remove(SECRET_OUTPUT_KUBE_CONF);
            secrets.put(parameterName.get(), kubeConf);
            resourcesKv.addSecretsToKvEngine(kvPath, secrets);
            LOG.info("Kubeconfig of cluster [id='{}'] stored in Vault as config parameter '{}'", kvPath, parameterName.get());
        }
    }

    private void processSuccessfulClusterInstall(String userUuid,
                                                 ClusterCapabilityService clusterCapabilityService,
                                                 ClusterCreateRequest clusterCreateRequest) {
        // Update capability status
        clusterCapabilityService.setStatus(CapabilityServiceStatus.READY);
        this.clusterCapabilityServicePersistence.update(clusterCapabilityService);
        // If a cluster is managed, read config parameters from request and write to Vault
        if (clusterCapabilityService.getManaged()) {
            this.readConfigParametersFromRequestAndWriteToVault(clusterCreateRequest, clusterCapabilityService);
        }
        // Reread config from Vault
        Map<String, String> secretsOfClusterFromVault = new HashMap<>();
        try {
            secretsOfClusterFromVault = this.vaultAdminClient.kv("resources").getSecretsOfPathOrThrow(clusterCapabilityService.getServiceId().toString()).getData();
        } catch (VaultKvSecretsNotFoundException e) {
            LOG.debug("Vault has no secrets for ClusterCapabilityService '" + clusterCapabilityService.getServiceId() + "'. Proceeding ...");
        }

        var serviceMetaData = clusterCapabilityService.getMeta();
        Set<Map.Entry<String, String>> configParametersFromClusterRequest = clusterCreateRequest.getConfigParameterValues().entrySet();
        List<ActionConfigParameter> configParametersFromCapabilityDefinition = clusterCapabilityService.getCapability().getActions().get(ActionType.INSTALL).getConfigParameters();

        // iterate through config parameters from vault
        for (Map.Entry<String, String> secretConfigParameter : secretsOfClusterFromVault.entrySet()) {

            // if config parameter is in capability
            Optional<ActionConfigParameter> configParameterOptional = configParametersFromCapabilityDefinition.stream().filter(p -> p.getName().equals(secretConfigParameter.getKey())).findFirst();

            if (configParameterOptional.isPresent()) {
                switch (configParameterOptional.get().getValueType()) {
                    case KUBE_CONF -> {

                        LOG.info("Processing config parameter of type KUBE_CONF for cluster");

                        // add custom additional meta data
                        String rawYaml = secretConfigParameter.getValue();
                        // can only process provided kubeConfig
                        if (rawYaml.length() > 0) {
                            KubernetesKubeConfig kubernetesKubeConfig = KubernetesKubeConfig.loadKubeConfig(new StringReader(rawYaml));
                            serviceMetaData.put("cluster_name", (String) kubernetesKubeConfig.getCurrentCluster().get("name"));
                            serviceMetaData.put("cluster_user", (String) kubernetesKubeConfig.getCurrentUser().get("name"));
                        }
                    }
                }
            }
        }

        // Cluster persistence + owner access control are handled by
        // ClusterCapabilityServicePersistence.save(...) (DB); no Consul node/service
        // registration is created for the cluster anymore.
        // Send notification
        this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                userUuid,
                NotificationCategory.RESOURCES, NotificationSubCategory.CLUSTER, NotificationEventType.CREATED,
                ClusterNotifications.payload(clusterCapabilityService)
        ));
    }

    private void readConfigParametersFromRequestAndWriteToVault(ClusterCreateRequest clusterCreateRequest, ClusterCapabilityService clusterCapabilityService) {
        var configParametersForVault = new HashMap<String, String>();

        // Parse config parameter from request to evaluate if values should be pushed to vault
        List<ActionConfigParameter> configParametersFromCapabilityDefinition = clusterCapabilityService.getCapability().getActions().get(ActionType.INSTALL).getConfigParameters();

        for (var configParameterValueEntry : clusterCreateRequest.getConfigParameterValues().entrySet()) {

            // check if parameter in request is in capability definition
            Optional<ActionConfigParameter> configParameterOptional = configParametersFromCapabilityDefinition.stream().filter(p -> p.getName().equals(configParameterValueEntry.getKey())).findFirst();
            if (configParameterOptional.isPresent()) {
                // check for RequiredType (if always -> add always to vault; if skip -> only add if action is skipped)
                ActionConfigParameterRequiredType actionConfigParameterRequiredType = configParameterOptional.get().getRequiredType();
                if (actionConfigParameterRequiredType.equals(ActionConfigParameterRequiredType.ALWAYS)) {
                    configParametersForVault.put(configParameterValueEntry.getKey(), configParameterValueEntry.getValue());
                    LOG.info("Added config parameter with key '" + configParameterValueEntry.getKey() + "' (RequiredType: ALWAYS)");
                } else if (actionConfigParameterRequiredType.equals(ActionConfigParameterRequiredType.SKIP) && clusterCreateRequest.getSkipInstall()) {
                    configParametersForVault.put(configParameterValueEntry.getKey(), configParameterValueEntry.getValue());
                    LOG.info("Added config parameter with key '" + configParameterValueEntry.getKey() + "' (RequiredType: SKIP)");
                }

            } else {
                LOG.error("Config parameter of CreateRequest with key '" + configParameterValueEntry.getKey()
                        + "' is not in the config parameters of capability '" + clusterCapabilityService.getServiceName() + "'");
            }
        }

        // add cluster config parameters to vault, if present
        if (configParametersForVault.size() > 0) {
            // addSecretsToKvEngine writes a new version of the secret and replaces all keys: merge with the existing
            // secret, which already holds e.g. the kubeconfig written through the secret channel of the job
            var resourcesKv = this.vaultAdminClient.kv("resources");
            var kvPath = clusterCapabilityService.getServiceId().toString();
            var mergedSecrets = new HashMap<String, String>();
            resourcesKv.getSecretsOfPath(kvPath).ifPresent(existing -> mergedSecrets.putAll(existing.getData()));
            mergedSecrets.putAll(configParametersForVault);
            resourcesKv.addSecretsToKvEngine(kvPath, mergedSecrets);
            LOG.info("Config parameters have been saved to vault");
        }
    }
}
