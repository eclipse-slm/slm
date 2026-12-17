package org.eclipse.slm.service_management.features.service_offerings.importer;

import org.eclipse.slm.common.model.DeploymentType;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingReferencedFileNotFound;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOFileImport;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinitionDTOFileImport;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinitionDTOFileImport;
import kotlin.NotImplementedError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.FileCopyUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;

public class ServiceOfferingVersionUtil {

    static {
        DTOConfig.configureModelMapper();
    }

    private static final Logger LOG = LoggerFactory.getLogger(ServiceOfferingVersionUtil.class);

    public static ServiceOfferingVersionDTOApi convertDTOFileImportToDTOApi(
            ServiceOfferingVersionDTOFileImport serviceOfferingVersionDTOFileImport, File directory)
            throws ServiceOfferingReferencedFileNotFound {

        ServiceOfferingVersionDTOApi serviceOfferingVersionDTOApi;
        if (serviceOfferingVersionDTOFileImport.getDeploymentDefinition().getDeploymentType().equals(DeploymentType.DOCKER_COMPOSE)) {
            serviceOfferingVersionDTOApi = ServiceOfferingVersionUtil.convertDockerComposeServiceOfferingFromDTOFileImportToDTOApi(
                    serviceOfferingVersionDTOFileImport, directory);
        }
        else if (serviceOfferingVersionDTOFileImport.getDeploymentDefinition().getDeploymentType().equals(DeploymentType.KUBERNETES)) {
            serviceOfferingVersionDTOApi = ServiceOfferingVersionUtil.convertKubernetesServiceOfferingFromDTOFileImportToDTOApi(
                    serviceOfferingVersionDTOFileImport, directory);
        }
        else {
            throw new NotImplementedError();
        }

        serviceOfferingVersionDTOApi.setBillOfMaterials(
                readBillOfMaterials(serviceOfferingVersionDTOFileImport.getBomFilename(), directory));

        return serviceOfferingVersionDTOApi;
    }

    /**
     * Content of the bill of materials file of a version (a file directly in the directory of the service offering
     * definition), null if the version references none. Checked when the version is saved.
     *
     * @throws ServiceOfferingReferencedFileNotFound if the referenced file does not exist or can't be read
     */
    public static String readBillOfMaterials(String bomFilename, File directory) throws ServiceOfferingReferencedFileNotFound {
        if (bomFilename == null || bomFilename.isBlank()) {
            return null;
        }
        var files = directory.listFiles();
        var bomFile = files == null ? java.util.Optional.<File>empty()
                : Arrays.stream(files).filter(f -> f.isFile() && f.getName().equals(bomFilename)).findAny();
        if (bomFile.isEmpty()) {
            throw new ServiceOfferingReferencedFileNotFound("Bill of materials file '" + bomFilename
                    + "' in directory '" + directory.getAbsolutePath() + "' not found");
        }
        try {
            return Files.readString(bomFile.get().toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ServiceOfferingReferencedFileNotFound("Bill of materials file '" + bomFilename
                    + "' in directory '" + directory.getAbsolutePath() + "' can't be read");
        }
    }

    private static ServiceOfferingVersionDTOApi convertDockerComposeServiceOfferingFromDTOFileImportToDTOApi
            (ServiceOfferingVersionDTOFileImport serviceOfferingVersionDTOFileImport, File directory)
            throws ServiceOfferingReferencedFileNotFound {

        var serviceOfferingVersionDTOApi = ObjectMapperUtils.map(serviceOfferingVersionDTOFileImport, ServiceOfferingVersionDTOApi.class);
        var dockerComposeServiceOfferingInitFiles = directory.listFiles();

        var deploymentDefinitionDTOFileImport = (DockerComposeDeploymentDefinitionDTOFileImport)(serviceOfferingVersionDTOFileImport.getDeploymentDefinition());
        var deploymentDefinition = new DockerComposeDeploymentDefinition();

        // Compose file
        var composeFile = Arrays.stream(dockerComposeServiceOfferingInitFiles)
                .filter(f -> f.getName().equals(deploymentDefinitionDTOFileImport.getComposeFilename())).findAny();
        if (composeFile.isPresent()) {
            try {
                var composeFileContent = FileCopyUtils.copyToString(new InputStreamReader(new FileInputStream(composeFile.get())));
                deploymentDefinition.setComposeFile(composeFileContent);
            } catch (IOException e) {
                throw new ServiceOfferingReferencedFileNotFound("Compose file '" + deploymentDefinitionDTOFileImport.getComposeFilename()
                        + "' in directory '" + directory.getAbsolutePath() + "' can't be read");
            }
        }

        // .env file
        var dotEnvFile = Arrays.stream(dockerComposeServiceOfferingInitFiles).filter(f -> f.getName().equals(".env")).findAny();
        if (dotEnvFile.isPresent()) {
            try {
                var dotEnvFileContent = FileCopyUtils.copyToString(new InputStreamReader(new FileInputStream(dotEnvFile.get())));
                deploymentDefinition.setDotEnvFile(dotEnvFileContent);
            } catch (IOException e) {
                throw new ServiceOfferingReferencedFileNotFound("File '.env' in directory '"
                        + directory.getAbsolutePath() + "' can't be read");
            }
        }

        // env files
        var envFiles = new HashMap<String, String>();
        for (var envFilename : deploymentDefinitionDTOFileImport.getEnvFilenames()) {
            var envFile = Arrays.stream(dockerComposeServiceOfferingInitFiles)
                    .filter(f -> f.getName().equals(envFilename)).findAny();
            if (envFile.isPresent()) {
                try {
                    var envFileContent = FileCopyUtils.copyToString(new InputStreamReader(new FileInputStream(envFile.get())));
                    envFiles.put(envFilename, envFileContent);
                } catch (IOException e) {
                    throw new ServiceOfferingReferencedFileNotFound("Env file '" + envFilename + "' in directory '"
                            + directory.getAbsolutePath() + "' can't be read");
                }
            }
        }
        deploymentDefinition.setEnvFiles(envFiles);

        serviceOfferingVersionDTOApi.setDeploymentDefinition(deploymentDefinition);

        return serviceOfferingVersionDTOApi;
    }


    private static ServiceOfferingVersionDTOApi convertKubernetesServiceOfferingFromDTOFileImportToDTOApi
            (ServiceOfferingVersionDTOFileImport serviceOfferingVersionDTOFileImport, File directory)
            throws ServiceOfferingReferencedFileNotFound {

        var serviceOfferingVersionDTOApi = ObjectMapperUtils.map(serviceOfferingVersionDTOFileImport, ServiceOfferingVersionDTOApi.class);
        var serviceOfferingInitFiles = directory.listFiles();

        var deploymentDefinitionDTOFileImport = (KubernetesDeploymentDefinitionDTOFileImport)(serviceOfferingVersionDTOFileImport.getDeploymentDefinition());
        var deploymentDefinition = new KubernetesDeploymentDefinition();

        // Manifest file
        var manifestFile = Arrays.stream(serviceOfferingInitFiles)
                .filter(f -> f.getName().equals(deploymentDefinitionDTOFileImport.getManifestFilename())).findAny();
        if (manifestFile.isPresent()) {
            try {
                var manifestFileContent = FileCopyUtils.copyToString(new InputStreamReader(new FileInputStream(manifestFile.get())));
                deploymentDefinition.setManifestFile(manifestFileContent);
            } catch (IOException e) {
                throw new ServiceOfferingReferencedFileNotFound("Manifest file '" + deploymentDefinitionDTOFileImport.getManifestFilename()
                        + "' in directory '" + directory.getAbsolutePath() + "' can't be read");
            }
        }

        serviceOfferingVersionDTOApi.setDeploymentDefinition(deploymentDefinition);

        return serviceOfferingVersionDTOApi;
    }

}
