package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.model.acl.policies.Policy;
import org.eclipse.slm.common.consul.model.catalog.CatalogRegistration;
import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.exceptions.VaultKvSecretsNotFoundException;
import org.eclipse.slm.common.vault.model.acl.GroupType;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.resource_management.common.adapters.ResourcesConsulClient;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.KubernetesKubeConfig;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.clusters.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterRequiredType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilitiesConsulClient;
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

    private final KeycloakAdminClient keycloakAdminClient;

    public ClusterCreateFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            ConsulClientFactory consulClientFactory,
            CapabilitiesConsulClient capabilitiesConsulClient,
            MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry,
            KeycloakAdminClient keycloakAdminClient) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                consulClientFactory,
                capabilitiesConsulClient,
                multiHostCapabilitiesConsulClient,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
        this.keycloakAdminClient = keycloakAdminClient;
    }

    /**
     * Submits the INSTALL action of the cluster capability, unless the install is skipped.
     *
     * @throws ResponseStatusException if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public ClusterJob startInstallAction(
            MultiHostCapabilityService multiHostCapabilityService,
            JwtAuthenticationToken jwtAuthenticationToken,
            ClusterCreateRequest clusterCreateRequest
    ) {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_CREATE, multiHostCapabilityService,
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));
        clusterJob.setClusterCreateRequest(clusterCreateRequest);

        if(clusterCreateRequest.getSkipInstall()) {
            return clusterJob;
        }

        var capability = multiHostCapabilityService.getCapability();
        var capabilityAction = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);

        var vars = new HashMap<String, Object>();
        vars.put("resource_id", multiHostCapabilityService.getId());
        vars.put("service_name", multiHostCapabilityService.getServiceName());

        // The cluster members are the hosts of the job; the kubeconfig the playbook returns as slm_secret_outputs
        // (key kube_conf) is written to Vault resources/<clusterId> by the ansible_service
        this.clusterJobRegistry.submit(clusterJob, KeycloakTokenUtil.getToken(jwtAuthenticationToken), capabilityAction,
                ClusterTargets.ofMembers(multiHostCapabilityService), vars, secretOutputPath(multiHostCapabilityService));

        return clusterJob;
    }

    /** Vault location the INSTALL job writes its secret outputs to: {@code resources/<clusterId>}. */
    static String secretOutputPath(MultiHostCapabilityService multiHostCapabilityService) {
        return VAULT_ENGINE + "/" + multiHostCapabilityService.getId();
    }

    public ClusterJob create(
            MultiHostCapabilityService multiHostCapabilityService,
            JwtAuthenticationToken jwtAuthenticationToken,
            ClusterCreateRequest clusterCreateRequest
    ) throws ConsulLoginFailedException {
        multiHostCapabilityService.setStatus(CapabilityServiceStatus.INSTALL);
        this.multiHostCapabilitiesConsulClient.addMultiHostCapabilityService(
                
                multiHostCapabilityService
        );

        multiHostCapabilitiesConsulClient.addReadRuleForCapabilityServiceToResourcePolicy(
                
                multiHostCapabilityService
        );

        // initialize vault kv engine and add access for user
        var capabilityServiceId = multiHostCapabilityService.getId().toString();
        this.vaultAdminClient.kv("resources").addSecretsToKvEngine(
                capabilityServiceId,
                new HashMap<>()
        );
        LOG.info("Vault KV engine initialised");

        //region 2: now setup vault rules (for created secrets)

        // add policy for resource
        var resourceSecretsReadPolicyName = "policy_resource_" + capabilityServiceId;
        this.vaultAdminClient.acl().createOrUpdatePolicy(
                resourceSecretsReadPolicyName,
                "path \"resources/data/" + capabilityServiceId + "*\" { capabilities = [\"list\", \"read\"] }"
        );

        // add group with link to new read access policy
        var resourceSecretsReadGroupName = "group_resource_" + capabilityServiceId;
        this.vaultAdminClient.acl().createOrUpdateGroup(
                resourceSecretsReadGroupName,
                GroupType.EXTERNAL,
                Arrays.asList(resourceSecretsReadPolicyName)
        );
        var canonicalIdReadGroup = this.vaultAdminClient.acl().getGroupByName(resourceSecretsReadGroupName).getId();

        // Add group alias to link Keycloak role with read access group
        var keycloakRole = "resource_" + capabilityServiceId;
        var mountAccessor = this.vaultAdminClient.auth().getJwtAuthMethod().getAccessor();
        if (!mountAccessor.equals(""))
            this.vaultAdminClient.auth().addJwtGroupAlias(
                    keycloakRole,
                    mountAccessor,
                    canonicalIdReadGroup
            );
        else
            LOG.warn("Keycloak mount accessor not available!");

        LOG.info("Vault policy creation done");

        // The Keycloak realm role of the group alias: the creating user gets it, so that the user's own Vault login
        // can read the secrets of the cluster (e.g. the kubeconfig). Takes effect with the next token of the user.
        try {
            this.keycloakAdminClient.createRealmRoleAndAssignToUser(
                    KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), keycloakRole);
        } catch (RuntimeException e) {
            LOG.error("Failed to create Keycloak role '" + keycloakRole + "' and assign it to the creating user", e);
        }
        //endregion

        var clusterJob = this.startInstallAction(
                multiHostCapabilityService,
                jwtAuthenticationToken,
                clusterCreateRequest
        );

        if (clusterCreateRequest.getSkipInstall()) {
            this.processSuccessfulClusterInstall(clusterJob.getUserUuid(), multiHostCapabilityService, clusterCreateRequest);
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
        var multiHostCapabilityService = clusterJob.getMultiHostCapabilityService();
        this.provideKubeConfFromSecretOutput(multiHostCapabilityService);

        this.processSuccessfulClusterInstall(clusterJob.getUserUuid(), multiHostCapabilityService,
                clusterJob.getClusterCreateRequest());
    }

    private void provideKubeConfFromSecretOutput(MultiHostCapabilityService multiHostCapabilityService) {
        var kvPath = multiHostCapabilityService.getId();
        var parameterName = multiHostCapabilityService.getCapability().getActions().get(ActionType.INSTALL)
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
                                                 MultiHostCapabilityService multiHostCapabilityService,
                                                 ClusterCreateRequest clusterCreateRequest) {
        // Update capability status
        multiHostCapabilityService.setStatus(CapabilityServiceStatus.READY);
        this.multiHostCapabilitiesConsulClient.updateMultiHostCapabilityService(multiHostCapabilityService);
        // If a cluster is managed, read config parameters from request and write to Vault
        if (multiHostCapabilityService.getManaged()) {
            this.readConfigParametersFromRequestAndWriteToVault(clusterCreateRequest, multiHostCapabilityService);
        }
        // Reread config from Vault
        Map<String, String> secretsOfClusterFromVault = new HashMap<>();
        try {
            secretsOfClusterFromVault = this.vaultAdminClient.kv("resources").getSecretsOfPathOrThrow(multiHostCapabilityService.getId().toString()).getData();
        } catch (VaultKvSecretsNotFoundException e) {
            LOG.debug("Vault has no secrets for MultiHostCapabilityService '" + multiHostCapabilityService.getId() + "'. Proceeding ...");
        }

        // Prepare meta for consul
        var serviceMetaData = multiHostCapabilityService.getMeta();
        Set<Map.Entry<String, String>> configParametersFromClusterRequest = clusterCreateRequest.getConfigParameterValues().entrySet();
        List<ActionConfigParameter> configParametersFromCapabilityDefinition = multiHostCapabilityService.getCapability().getActions().get(ActionType.INSTALL).getConfigParameters();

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
                            // ToDo: Kubernetes - clarify handling of secrets which are not KUBE_CONF
                            //  serviceMetaData.put("cluster_namespace", clusterCreateRequest.getConfigParameterValues().containsKey("namespace") ? clusterCreateRequest.getConfigParameterValues().get("namespace") : "undefined");
                            //  serviceMetaData.put("cluster_address", kubernetesKubeConfig.getServer());
                            serviceMetaData.put("cluster_name", (String) kubernetesKubeConfig.getCurrentCluster().get("name"));
                            serviceMetaData.put("cluster_user", (String) kubernetesKubeConfig.getCurrentUser().get("name"));
                        }
                    }
                }
            }
        }
        multiHostCapabilityService.setMeta(serviceMetaData);

        // Create Consul node and service representing cluster
        String dummyAddress = multiHostCapabilityService.getCapability().getName().toLowerCase() + "-cluster"; // ToDo: if changed from x+"-cluster" then check for other occurrences -> e.g. in ResourcesManager
        var clusterService = CatalogRegistration.Service.builder(multiHostCapabilityService.getServiceName())
                .id(multiHostCapabilityService.getId())
                .address(dummyAddress)
                .tags(multiHostCapabilityService.getTags())
                .meta(serviceMetaData)
                .build();
        var consulNodeName = multiHostCapabilityService.getServiceName();
        Map<String, String> nodeMetaData = new HashMap<String, String>();
        nodeMetaData.put("resource_id", multiHostCapabilityService.getId().toString());
        nodeMetaData.put("resource_managed", String.valueOf(multiHostCapabilityService.getManaged()));
        nodeMetaData.put("resource_type", "cluster"); // ToDo: change to generic ResourceType when introduced & then check for other occurrences -> e.g. in ResourcesManager
        nodeMetaData.putAll(serviceMetaData);
        var catalogRegistration = CatalogRegistration.builder()
                .nodeName(consulNodeName)
                .id(multiHostCapabilityService.getId().toString())
                .address(dummyAddress)
                .nodeMeta(nodeMetaData)
                .service(clusterService)
                .build();
        this.consulAdminClient.nodes().registerEntity(catalogRegistration);
        // Create policy for resource
        var resourcePolicyName = ResourcesConsulClient.getResourcePolicyName(multiHostCapabilityService.getServiceId());
        var resourcePolicyRule =  "node \"" + multiHostCapabilityService.getId() + "\" { policy = \"read\" }";
        var resourcePolicy = Policy.builder(resourcePolicyName)
                .description("Access policy for resource '" + multiHostCapabilityService.getId() + "'")
                .rules(resourcePolicyRule)
                .build();
        var createdPolicy = this.consulAdminClient.acl().createPolicy(resourcePolicy);
        // Assign resource policy to owner group role
        var roleName = clusterCreateRequest.getFullPathOwnerGroupId();
        this.consulAdminClient.acl().addPolicyToRole(roleName, createdPolicy.getId());
        // Send notification
        this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                userUuid,
                NotificationCategory.RESOURCES, NotificationSubCategory.CLUSTER, NotificationEventType.CREATED,
                null
        ));
    }

    private void readConfigParametersFromRequestAndWriteToVault(ClusterCreateRequest clusterCreateRequest, MultiHostCapabilityService multiHostCapabilityService) {
        var configParametersForVault = new HashMap<String, String>();

        // Parse config parameter from request to evaluate if values should be pushed to vault
        List<ActionConfigParameter> configParametersFromCapabilityDefinition = multiHostCapabilityService.getCapability().getActions().get(ActionType.INSTALL).getConfigParameters();

        for (var configParameterValueEntry : clusterCreateRequest.getConfigParameterValues().entrySet()) {

            // check if parameter in request is in capability definition
            Optional<ActionConfigParameter> configParameterOptional = configParametersFromCapabilityDefinition.stream().filter(p -> p.getName().equals(configParameterValueEntry.getKey())).findFirst();
            if (configParameterOptional.isPresent()) {
                // ToDo: Kubernetes - config parameter durchgehen
                // if secret = false => consul + policy
                // if secret = true => vault + policy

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
                        + "' is not in the config parameters of capability '" + multiHostCapabilityService.getServiceName() + "'");
            }
        }

        // add cluster config parameters to vault, if present
        if (configParametersForVault.size() > 0) {

            // addSecretsToKvEngine writes a new version of the secret and replaces all keys: merge with the existing
            // secret, which already holds e.g. the kubeconfig written through the secret channel of the job
            var resourcesKv = this.vaultAdminClient.kv("resources");
            var kvPath = multiHostCapabilityService.getId().toString();
            var mergedSecrets = new HashMap<String, String>();
            resourcesKv.getSecretsOfPath(kvPath).ifPresent(existing -> mergedSecrets.putAll(existing.getData()));
            mergedSecrets.putAll(configParametersForVault);
            resourcesKv.addSecretsToKvEngine(kvPath, mergedSecrets);
            LOG.info("Config parameters have been saved to vault");
        }
    }
}
