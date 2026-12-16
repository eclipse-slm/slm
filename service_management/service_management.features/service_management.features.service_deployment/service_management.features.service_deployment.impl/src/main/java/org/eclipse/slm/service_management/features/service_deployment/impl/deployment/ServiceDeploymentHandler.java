package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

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

    public DeploymentJobRun deployServiceOfferingToResource(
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
        var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.DEPLOY, serviceHoster.getCapabilityService().getCapability());
        var resourceId = getResourceIdOfServiceHoster(serviceHoster);
        var serviceName = serviceHoster.getCapabilityService().getServiceName();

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
                try (var ignored = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues(), serviceId)) {
                    deployableComposeFile = this.getDeployableComposeFile(serviceOfferingVersion, serviceOrder);
                }
                serviceMetaData = this.getServiceMetaData(serviceOfferingVersion, serviceOrder, deployableComposeFile);
                servicePorts = this.getServicePorts(serviceOfferingVersion, serviceOrder, deployableComposeFile);

                vars.put("service_id", serviceId.toString());
                vars.put("service_name", serviceName);
                // Service option values may contain secrets; they are part of the compose file (normal vars, visible
                // in the job request of the ansible_service).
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
                try (var ignored = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues(), serviceId)) {
                    deployableManifest = KubernetesManifestFileParser.manifestFinalizer(
                            this.getDeployableManifestFile(serviceOfferingVersion, serviceOrder));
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
                var archive = (FileArchiveDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
                if (archive.getArchivePath().isEmpty()) {
                    throw new InvalidServiceOfferingDefinitionException("No archive uploaded to service offering version '"
                            + serviceOfferingVersion.getVersion() + "'");
                }
                // Offering-specific variables first, the variables of the core below always win
                var optionValues = serviceOptionValuesByKey(serviceOfferingVersion, serviceOrder);
                for (var variable : archive.getVariables().entrySet()) {
                    var value = variable.getValue();
                    vars.put(variable.getKey(), value instanceof String text ? substituteOptionValues(text, optionValues) : value);
                }
                for (var variable : archive.getSecretVariables().entrySet()) {
                    secretVars.put(variable.getKey(), substituteOptionValues(variable.getValue(), optionValues));
                }
                vars.put("service_id", serviceId.toString());
                vars.put("service_name", serviceName);
                vars.put("service_version", serviceOfferingVersion.getVersion());
                vars.put("artifact_sha256", archive.getSha256());
                vars.put("artifact_filename", archive.getArchiveFilename());
                vars.put("archive_type", archive.getArchiveType());
                // Short-lived pre-signed URL, a secret of the job
                secretVars.put("artifact_url", this.minioClient.getPresignedGetUrl(CODESYS_BUCKET,
                        archive.getArchivePath(), CODESYS_URL_VALIDITY));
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

    private static Map<String, String> serviceOptionValuesByKey(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder)
            throws ServiceOptionNotFoundException {
        var result = new HashMap<String, String>();
        for (var optionValue : serviceOrder.getServiceOptionValues()) {
            result.put(serviceOfferingVersion.getServiceOptionOfValue(optionValue).getKey(), String.valueOf(optionValue.getValue()));
        }
        return result;
    }

    /** Replaces {@code ${<service option key>}} by the value of the order; an unknown key is an invalid definition. */
    static String substituteOptionValues(String text, Map<String, String> optionValues) throws InvalidServiceOfferingDefinitionException {
        var matcher = java.util.regex.Pattern.compile("\\$\\{([^}]+)}").matcher(text);
        var result = new StringBuilder();
        while (matcher.find()) {
            var value = optionValues.get(matcher.group(1));
            if (value == null) {
                throw new InvalidServiceOfferingDefinitionException("No value of service option '" + matcher.group(1) + "' for variable");
            }
            matcher.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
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
        // TODO: Get full path owner group id from REST call that initiated the service deployment instead of reconstructing / assuming it here
        var fullPathOwnerGroupId = "/users/" + userUuid;

        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL) {
            LOG.info("Service '" + serviceInstance.getId() + "' deployed for user '" + userUuid + "'");

            this.serviceInstancePersistence.create(serviceInstance, fullPathOwnerGroupId);

            serviceOrder.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
            this.serviceInstanceEventMessageSender.sendMessage(
                    serviceInstance, ServiceInstanceEventType.CREATED, Set.of(fullPathOwnerGroupId));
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
