package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import tools.jackson.core.JacksonException;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.kubernetes.KubernetesManifestFile;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFile;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFileParser;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.kubernetes.KubernetesManifestFileParser;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.dockercontainer.DockerContainerServiceOfferingOrderUtil;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.apache.commons.lang3.NotImplementedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;

@Component
public class ServiceDeploymentHandler extends AbstractServiceDeploymentHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ServiceDeploymentHandler.class);

    /** Minio bucket of the CODESYS applications (see ServiceOfferingVersionHandler). */
    private static final String CODESYS_BUCKET = "slm";
    private static final Duration CODESYS_URL_VALIDITY = Duration.ofMinutes(60);

    private final MinioClient minioClient;

    private final ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;


    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    private final ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer;

    public ServiceDeploymentHandler(ServiceJobRegistry serviceJobRegistry,
                                    ResourceManagementClientFactory resourceManagementClientFactory,
                                    ServiceOrderJpaRepository serviceOrderJpaRepository,
                                    ServiceInstancePersistence serviceInstancePersistence,
                                    ServiceInstanceEventMessageSender serviceInstanceEventMessageSender,
                                    MinioClient minioClient,
                                    ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer) {
        super(resourceManagementClientFactory, serviceInstancePersistence, serviceJobRegistry);
        this.minioClient = minioClient;
        this.serviceInstanceClientCredentialsIssuer = serviceInstanceClientCredentialsIssuer;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstanceEventMessageSender = serviceInstanceEventMessageSender;
    }

    /**
     * Resource (device or cluster) of the capability service a deployment goes to, read with the caller's rights (so
     * it also checks that the caller may use the capability service).
     */
    public UUID getResourceIdOfCapabilityService(JwtAuthenticationToken jwtAuthenticationToken, UUID capabilityServiceId)
            throws CapabilityServiceNotFoundException {
        return getResourceIdOfServiceHoster(this.getServiceHoster(jwtAuthenticationToken, capabilityServiceId));
    }

    /**
     * Starts the deployment job of a new service instance. If the job cannot be started, the client issued for the
     * instance is deleted again.
     */
    public DeploymentJobRun deployServiceOfferingToResource(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceOfferingVersion serviceOfferingVersion,
            ServiceOrder serviceOrder)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        try {
            return this.startDeployment(jwtAuthenticationToken, serviceOfferingVersion, serviceOrder);
        } catch (Exception e) {
            this.deleteClientOfRejectedDeployment(serviceOfferingVersion, serviceOrder);
            throw e;
        }
    }

    /** Not if the instance exists or another operation of it is running (e.g. the same order was started twice). */
    private void deleteClientOfRejectedDeployment(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder) {
        var serviceInstanceId = serviceOrder.getServiceInstanceId();
        try {
            if (serviceInstanceId != null
                    && ServiceInstanceClientCredentialsIssuer.usesClientSecret(serviceOfferingVersion,
                            serviceOrder.getServiceOptionValues())
                    && !this.serviceJobRegistry.isOperationRunning(serviceInstanceId)
                    && this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId).isEmpty()) {
                this.serviceInstanceClientCredentialsIssuer.deleteClient(serviceInstanceId);
            }
        } catch (RuntimeException e) {
            // keeps the original error; OrphanedInstanceClientCleanup removes the client later
            LOG.warn("Client of service instance [id='{}'] could not be cleaned up ({})", serviceInstanceId,
                    e.getClass().getSimpleName());
        }
    }

    private DeploymentJobRun startDeployment(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceOfferingVersion serviceOfferingVersion,
            ServiceOrder serviceOrder)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {

        // Decided by ServiceOfferingOrderHandler (deployment variables may depend on it)
        var serviceId = serviceOrder.getServiceInstanceId() != null ? serviceOrder.getServiceInstanceId() : UUID.randomUUID();
        serviceOrder.setServiceInstanceId(serviceId);
        var serviceOfferingDeploymentType = serviceOfferingVersion.getDeploymentType();
        var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, serviceOrder.getDeploymentCapabilityServiceId());
        serviceOrder.setDeploymentCapabilityServiceId(serviceOrder.getDeploymentCapabilityServiceId());
        var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.DEPLOY, serviceHoster, jwtAuthenticationToken);
        var resourceId = getResourceIdOfServiceHoster(serviceHoster);
        var serviceName = serviceHoster.getCapabilityService().getServiceName();
        // Before credentials for the instance are issued; checked again when the job is submitted
        this.checkChangeControl(ChangeRequestAction.DEPLOY, resourceId, serviceId);

        Map<String, String> serviceMetaData = new HashMap<>();
        List<Integer> servicePorts = new ArrayList<>();
        // Docker registry credentials stay in Vault and reach the playbook as slm_secrets.refs.docker_registry_<i>
        var secretRefs = ServiceRepositorySecretRefs.of(serviceOfferingVersion);
        var secretVars = new HashMap<String, String>();
        HashMap<String, Object> vars = new HashMap<>();
        switch (serviceOfferingDeploymentType) {
            case DOCKER_CONTAINER:
            case DOCKER_COMPOSE: {
                DockerComposeFile deployableComposeFile;
                try (var clientSecret = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues(), serviceId)) {
                    deployableComposeFile = this.getDeployableComposeFile(serviceOfferingVersion, serviceOrder);
                    clientSecret.addSecretVarTo(secretVars);
                }
                serviceMetaData = this.getServiceMetaData(serviceOfferingVersion, serviceOrder, deployableComposeFile);
                servicePorts = this.getServicePorts(serviceOfferingVersion, serviceOrder, deployableComposeFile);

                vars.put("service_id", serviceId.toString());
                vars.put("service_name", serviceName);
                // Service option values may contain secrets; they are part of the compose file (normal vars, visible
                // in the job request of the ansible_service). An issued client secret is also a secret var, so the
                // ansible_service masks it in the job log.
                vars.put("docker_compose_file", deployableComposeFile);

                if (serviceHoster.getCapabilityService().getCapability().getName().toLowerCase().contains("transferapp")) {
                    Map<String, String> configYaml = new HashMap<>() {{
                        put("Name", serviceOfferingVersion.getServiceOffering().getName());
                        put("Description", serviceOfferingVersion.getServiceOffering().getShortDescription());
                        put("Version", serviceOfferingVersion.getVersion());
                    }};
                    vars.put("config_yml", configYaml);
                }
                break;
            }
            case KUBERNETES: {
                Object deployableManifest;
                try (var clientSecret = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues(), serviceId)) {
                    deployableManifest = KubernetesManifestFileParser.manifestFinalizer(
                            this.getDeployableManifestFile(serviceOfferingVersion, serviceOrder));
                    clientSecret.addSecretVarTo(secretVars);
                }

                // resource_id is the capability service id here (unchanged playbook variable contract)
                vars.put("resource_id", serviceOrder.getDeploymentCapabilityServiceId().toString());
                vars.put("service_id", serviceId.toString());
                vars.put("service_name", serviceName);
                vars.put("manifest_file", deployableManifest);
                // Cluster hoster: the kubeconfig of the cluster stays in Vault resources/<cluster id> (written by the
                // INSTALL job of Resource Management); the playbook reads it as slm_secrets.refs.kubernetes_cluster. The
                // cluster id is the id of the deployment capability service. A single-host capability (e.g. K3s single)
                // has no such secret, its playbooks read the kubeconfig on the host.
                if (serviceHoster.getCapabilityService() instanceof ClusterCapabilityService) {
                    secretRefs.add(kubernetesClusterSecretRef(serviceOrder.getDeploymentCapabilityServiceId()));
                }
                break;
            }

            case CODESYS:{
                var codesysDeploymentDefinition = (CodesysDeploymentDefinition)serviceOfferingVersion.getDeploymentDefinition();
                vars.put("service_id", serviceId.toString());
                vars.put("service_name", serviceName);
                // The application is fetched by the playbook via a short-lived pre-signed URL; the URL is a secret
                secretVars.put("application_url", this.minioClient.getPresignedGetUrl(CODESYS_BUCKET,
                        codesysDeploymentDefinition.getApplicationPath(), CODESYS_URL_VALIDITY));
            }
            break;
            case FILE_ARCHIVE: {
                // A client secret may only be referenced in the secretVariables of the offering
                try (var clientSecret = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues(), serviceId)) {
                    FileArchiveDeploymentVariables.add(this.minioClient, serviceOfferingVersion,
                            serviceOrder.getServiceOptionValues(), serviceId, serviceName, vars, secretVars,
                            clientSecret.optionIds());
                    clientSecret.addSecretVarTo(secretVars);
                }
            }
            break;
            default:
                throw new NotImplementedException("Deployment Type '" + serviceOfferingDeploymentType + "' not supported");
        }

        var serviceInstance = new ServiceInstance(
                serviceId,
                new ArrayList<>(),
                serviceMetaData,
                resourceId,
                serviceHoster.getCapabilityService().getServiceId(),
                serviceOfferingVersion.getServiceOffering().getId(),
                serviceOfferingVersion.getId(),
                servicePorts,
                new ArrayList<>()
        );

        serviceOrder.setContentHash(serviceOfferingVersion.getContentHash());
        var deploymentJobRun = new DeploymentJobRun(
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance, serviceOrder);
        this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                serviceHoster, serviceName, vars, secretRefs, secretVars, deploymentJobRun);

        return deploymentJobRun;
    }

    private Map<String, String> getServiceMetaData(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder,
                                                   DockerComposeFile deployableComposeFile) {
        var serviceMetaData = new HashMap<String, String>();
        switch (serviceOfferingVersion.getDeploymentType()) {
            case DOCKER_CONTAINER:
                var dockerContainerServiceOffering = (DockerContainerDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
                serviceMetaData = DockerContainerServiceOfferingOrderUtil
                        .getServiceMetaData(dockerContainerServiceOffering);
                break;

            case DOCKER_COMPOSE:
                var dockerComposeServiceOffering = (DockerComposeDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
                serviceMetaData = DockerComposeFileParser.getServiceMetaData(deployableComposeFile);
                break;

            case KUBERNETES:
                break;

            default:
                throw new NotImplementedException("Deployment Type '" + serviceOfferingVersion.getDeploymentType() + "' not supported");
        }

        return serviceMetaData;
    }

    private List<Integer> getServicePorts(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder,
                                                   DockerComposeFile deployableComposeFile) {
        List<Integer> servicePorts = new ArrayList<Integer>();
        switch (serviceOfferingVersion.getDeploymentType()) {
            case DOCKER_CONTAINER:
            case DOCKER_COMPOSE:
                servicePorts = DockerComposeFileParser.getServicePorts(deployableComposeFile);
                break;

            case KUBERNETES:
                break;

            default:
                throw new NotImplementedException("Deployment Type '" + serviceOfferingVersion.getDeploymentType() + "' not supported");
        }

        servicePorts.addAll(serviceOfferingVersion.getServicePorts());

        return servicePorts;
    }

    private DockerComposeFile getDeployableComposeFile(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException {
        DockerComposeFile deployableComposeFile = null;
        switch (serviceOfferingVersion.getDeploymentType())
        {
            case DOCKER_CONTAINER:
                deployableComposeFile = DockerContainerServiceOfferingOrderUtil
                        .generateDockerComposeFile(serviceOfferingVersion, serviceOrder);
                break;

            case DOCKER_COMPOSE:
                deployableComposeFile = DockerComposeFileParser.generateDeployableComposeFileForServiceOffering(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues());
                break;
        }

        if (deployableComposeFile == null) {
            throw new RuntimeException("Unable to create deployable Docker Compose File for order of service offering '"
                    + serviceOfferingVersion.getId() + "' version '" + serviceOfferingVersion.getVersion() + "'");
        }
        else {
            return deployableComposeFile;
        }
    }


    private KubernetesManifestFile getDeployableManifestFile(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder)
            throws InvalidServiceOfferingDefinitionException {
        KubernetesManifestFile deployableManifestFile = null;
        switch (serviceOfferingVersion.getDeploymentType())
        {
            case KUBERNETES:
                deployableManifestFile = KubernetesManifestFileParser.generateDeployableManifestFileForServiceOffering(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues()
                );
                break;
        }

        if (deployableManifestFile == null) {
            throw new RuntimeException("Unable to create deployable Docker Compose File for order of service offering '"
                    + serviceOfferingVersion.getId() + "' version '" + serviceOfferingVersion.getVersion() + "'");
        }
        else {
            return deployableManifestFile;
        }
    }


    /**
     * Completes the deployment after the final job event of its ansible job (see
     * {@link org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler}): on
     * success the DB representation of the new service instance (with the access policy of its owner group) is created; any other final
     * status fails the order. The order is saved in both cases.
     */
    public void onDeploymentJobFinished(DeploymentJobRun jobDetails, AnsibleJobEventMessage event) {
        var userUuid = jobDetails.getUserUuid();
        var serviceInstance = jobDetails.getServiceInstance();
        var serviceOrder = jobDetails.getServiceOrder();
        serviceOrder.setType(ServiceOrderType.DEPLOY);
        serviceOrder.setServiceOfferingVersionId(serviceInstance.getServiceOfferingVersionId());
        serviceOrder.setTriggeredBy(userUuid);
        serviceOrder.setAnsibleJobId(event.getJobId());
        // TODO: Get full path owner group id from REST call that initiated the service deployment instead of reconstructing / assuming it here
        // a job that runs as system for others belongs to them: the owners of an approved change request, or the user
        // a deployment started for when the production window opened
        var owner = serviceOrder.getOnBehalfOf() != null ? serviceOrder.getOnBehalfOf() : userUuid;
        // owners set by the order (also an empty list: e.g. an agent's change approved by a rule on a resource
        // without owner groups belongs to nobody, only administrators) win over the user of the job
        var owners = serviceOrder.getOwners() != null
                ? new java.util.LinkedHashSet<>(serviceOrder.getOwners())
                : new java.util.LinkedHashSet<>(java.util.List.of("/users/" + owner));

        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL) {
            LOG.info("Service '" + serviceInstance.getId() + "' deployed for " + owners);

            var operators = serviceOrder.getOperators() == null ? java.util.List.<String>of() : serviceOrder.getOperators();
            this.serviceInstancePersistence.create(serviceInstance, owners, operators);

            serviceOrder.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
            this.serviceInstanceEventMessageSender.sendMessage(
                    serviceInstance, ServiceInstanceEventType.CREATED, Set.copyOf(owners));
        }
        else {
            serviceOrder.setServiceOrderResult(ServiceOrderResult.FAILED);
            // Keycloak client of the instance, if the offering needed one (no-op otherwise)
            this.serviceInstanceClientCredentialsIssuer.deleteClient(serviceInstance.getId());
            LOG.info("Service not deployed for user '" + userUuid + "', because job '" + event.getJobId() + "' "
                    + event.getStatus());
        }

        this.serviceOrderJpaRepository.save(serviceOrder);
    }
}
