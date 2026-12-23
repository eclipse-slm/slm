package org.eclipse.slm.service_management.features.service_offerings.impl.servicerepositories;

import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard.ApiKey;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUserOrApiKey;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRepositoriesRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRepositoriesRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRepositoryNotFound;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepositoryCreateResponse;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepositoryDTOApiRead;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.modelmapper.TypeToken;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(ServiceRepositoriesRestApiConfig.BASE_PATH)
@Tag(name = ServiceRepositoriesRestApiConfig.TAG)
@AuthorizedAsSlmUserOrApiKey
public class ServiceRepositoriesRestController implements ServiceRepositoriesRestApi {

    private final ServiceRepositoryHandler serviceRepositoryHandler;

    private final ServiceVendorGuard serviceVendorGuard;

    public ServiceRepositoriesRestController(ServiceRepositoryHandler serviceRepositoryHandler,
                                             ServiceVendorGuard serviceVendorGuard) {
        this.serviceVendorGuard = serviceVendorGuard;
        this.serviceRepositoryHandler = serviceRepositoryHandler;
    }

    @Override
    public ResponseEntity<List<ServiceRepositoryDTOApiRead>> getRepositories(
            UUID serviceVendorId
    ) throws ServiceVendorAccessDenied, ServiceRepositoryNotFound {
        this.serviceVendorGuard.check(serviceVendorId, ApiKey.REFUSED);
        var serviceRepositories = this.serviceRepositoryHandler.getRepositoriesOfServiceVendor(serviceVendorId);

        List<ServiceRepositoryDTOApiRead> serviceRepositoriesDTO =
                ObjectMapperUtils.modelMapper.map(serviceRepositories, new TypeToken<List<ServiceRepositoryDTOApiRead>>() {}.getType());

        return ResponseEntity.ok(serviceRepositoriesDTO);
    }

    @Override
    public ResponseEntity<ServiceRepositoryCreateResponse> createRepository(
            UUID serviceVendorId,
            ServiceRepository serviceRepository
    ) throws ServiceVendorAccessDenied {
        this.serviceVendorGuard.check(serviceVendorId, ApiKey.REFUSED);
        serviceRepository.setId(UUID.randomUUID());
        serviceRepository.setServiceVendorId(serviceVendorId);
        serviceRepository = this.serviceRepositoryHandler.createOrUpdateServiceRepository(serviceRepository);

        var response = new ServiceRepositoryCreateResponse(serviceRepository.getId());

        return ResponseEntity.ok(response);
    }

    @Override
    public ResponseEntity<ServiceRepositoryCreateResponse> createOrUpdateRepository(
            UUID serviceVendorId,
            UUID serviceRepositoryId,
            ServiceRepository serviceRepository
    ) throws ServiceVendorAccessDenied {
        this.serviceVendorGuard.check(serviceVendorId, ApiKey.ALLOWED);
        serviceRepository.setId(serviceRepositoryId);
        serviceRepository.setServiceVendorId(serviceVendorId);
        serviceRepository = this.serviceRepositoryHandler.createOrUpdateServiceRepository(serviceRepository);

        var response = new ServiceRepositoryCreateResponse(serviceRepository.getId());

        return ResponseEntity.ok(response);
    }

    @Override
    public ResponseEntity<Void> deleteRepository(
            UUID serviceVendorId,
            UUID repositoryId
    ) throws ServiceVendorAccessDenied {
        this.serviceVendorGuard.check(serviceVendorId, ApiKey.REFUSED);
        this.serviceRepositoryHandler.deleteServiceRepository(serviceVendorId, repositoryId);

        return ResponseEntity.ok().build();
    }
}
