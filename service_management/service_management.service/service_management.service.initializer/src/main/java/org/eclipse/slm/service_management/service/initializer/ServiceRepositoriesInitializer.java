package org.eclipse.slm.service_management.service.initializer;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.common.utils.files.FilesUtil;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.eclipse.slm.service_management.service.client.ServiceManagementClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.FileNotFoundException;
import java.util.*;
import java.util.function.Function;

/**
 * Creates the service repositories (e.g. Docker registries with credentials) of {@code service-repositories.yaml}.
 * Credentials do not belong in a content repository: {@code address}, {@code username} and {@code password} may
 * contain placeholders {@code ${NAME}}, replaced by the environment variable {@code NAME} of the initializer (the
 * installer passes them). A repository with a placeholder whose variable is not set is skipped.
 */
@Component
public class ServiceRepositoriesInitializer extends AbstractInitializer {

    private Function<String, String> environment = System::getenv;

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRepositoriesInitializer.class);

    private Map<UUID, ServiceRepository> serviceRepositories = new HashMap<>();

    protected ServiceRepositoriesInitializer(ServiceManagementClientFactory serviceManagementClientFactory) {
        super(serviceManagementClientFactory);
    }


    public void init(String initDirectory) throws FileNotFoundException, JacksonException {
        var files = FilesUtil.findFiles(initDirectory, "service-repositories", ".yaml");
        if (files.length == 0) {
            LOG.info("No init file '" + initDirectory + "service-repositories.yaml' found " +
                    "--> Skipping initialization of service repositories");
        } else {
            var serviceRepositoriesInitFile = files[0];
            List<ServiceRepository> serviceRepositories = FilesUtil.loadFromFile(serviceRepositoriesInitFile, new TypeReference<List<ServiceRepository>>() {
            });
            for (var serviceRepository : serviceRepositories) {
                var missing = this.resolvePlaceholders(serviceRepository);
                if (!missing.isEmpty()) {
                    LOG.warn("Skipping service repository '{}' ({}): environment variables {} not set",
                            serviceRepository.getId(), serviceRepository.getAddress(), missing);
                    continue;
                }
                try {
                    this.serviceManagementClient.serviceRepositories().createOrUpdateRepository(
                            serviceRepository.getServiceVendorId(),
                            serviceRepository.getId(),
                            serviceRepository);
                    this.serviceRepositories.put(serviceRepository.getId(), serviceRepository);
                } catch (FeignResponseException e) {
                    // never log the repository itself: it contains the credentials
                    LOG.error("API call for service repository '" + serviceRepository.getId() + "' ("
                            + serviceRepository.getAddress() + ") failed: HTTP Code: " + e.getStatusCode()
                            + " | Message: " + e.getMessage());
                } catch (ServiceVendorAccessDenied e) {
                    throw new RuntimeException(e);
                }
            }

            LOG.info("Service repository initialization finished");

        }
    }

    void setEnvironment(Function<String, String> environment) {
        this.environment = environment;
    }

    /**
     * Replaces the placeholders in address, username and password.
     *
     * @return names of the variables that are not set (the repository is then left unchanged)
     */
    List<String> resolvePlaceholders(ServiceRepository serviceRepository) {
        var missing = new ArrayList<String>();
        var address = this.resolve(serviceRepository.getAddress(), missing);
        var username = this.resolve(serviceRepository.getUsername(), missing);
        var password = this.resolve(serviceRepository.getPassword(), missing);
        if (missing.isEmpty()) {
            serviceRepository.setAddress(address);
            serviceRepository.setUsername(username);
            serviceRepository.setPassword(password);
        }
        return missing;
    }

    private String resolve(String value, List<String> missing) {
        return EnvironmentPlaceholders.resolve(value, this.environment, missing);
    }
}

