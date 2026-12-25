package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingWriteGuard;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard.ApiKey;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.minio.model.exceptions.*;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUserOrApiKey;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionCreateException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.responses.ServiceOfferingVersionCreateResponse;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(ServiceOfferingVersionsRestApiConfig.BASE_PATH)
@Tag(name = ServiceOfferingVersionsRestApiConfig.TAG)
@AuthorizedAsSlmUserOrApiKey
public class ServiceOfferingVersionsRestController implements ServiceOfferingVersionsRestApi {


    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceOfferingWriteGuard writeGuard;

    public ServiceOfferingVersionsRestController(
            ServiceOfferingVersionHandler serviceOfferingVersionHandler,
            ServiceOfferingWriteGuard writeGuard) {
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.writeGuard = writeGuard;
    }

    @Override
    public ResponseEntity<List<ServiceOfferingVersionDTOApi>> getServiceOfferingVersionsOfServiceOffering(
            UUID serviceOfferingId
    ) throws ServiceOfferingNotFoundException {
        var serviceOfferingVersions = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionsOfServiceOffering(serviceOfferingId);

        var serviceOfferingVersionsDTOApi = ObjectMapperUtils
                .mapAll(serviceOfferingVersions, ServiceOfferingVersionDTOApi.class);
        var versionIdsWithBillOfMaterials = this.serviceOfferingVersionHandler.getVersionIdsWithBillOfMaterials(
                serviceOfferingVersions.stream().map(ServiceOfferingVersion::getId).toList());
        var maySeeSecrets = this.writeGuard.maySeeSecrets(serviceOfferingId);
        for (var dto : serviceOfferingVersionsDTOApi) {
            if (!maySeeSecrets) {
                OfferingSecrets.mask(dto);
            }
            dto.setHasBillOfMaterials(versionIdsWithBillOfMaterials.contains(dto.getId()));
        }

        return ResponseEntity.ok(serviceOfferingVersionsDTOApi);
    }

    @Override
    public ResponseEntity<ServiceOfferingVersionDTOApi> getServiceOfferingVersionById(
            UUID serviceOfferingId,
            UUID serviceOfferingVersionId) throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);

        var serviceOfferingVersionDTOApi = ObjectMapperUtils
                .map(serviceOfferingVersion, ServiceOfferingVersionDTOApi.class);
        serviceOfferingVersionDTOApi.setHasBillOfMaterials(
                this.serviceOfferingVersionHandler.hasBillOfMaterials(serviceOfferingVersionId));
        if (!this.writeGuard.maySeeSecrets(serviceOfferingId)) {
            OfferingSecrets.mask(serviceOfferingVersionDTOApi);
        }

        return ResponseEntity.ok(serviceOfferingVersionDTOApi);
    }

    @Override
    public ResponseEntity<List<ServiceRequirement>> getServiceOfferingVersionRequirementsById(
            UUID serviceOfferingId,
            UUID serviceOfferingVersionId) throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);

        return ResponseEntity.ok(serviceOfferingVersion.getServiceRequirements());
    }

    @Override
    public @ResponseBody ResponseEntity<Void> createOrUpdateServiceOfferingVersionRequirementsWithId(
            UUID serviceOfferingId,
            UUID serviceOfferingVersionId,
            List<ServiceRequirement> requirements) throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.REFUSED);
        this.serviceOfferingVersionHandler
                .updateServiceRequirements(serviceOfferingId, serviceOfferingVersionId, requirements);

        return new ResponseEntity<>(HttpStatus.OK);
    }

    @Override
    public ResponseEntity<ServiceOfferingVersionCreateResponse> createServiceOfferingVersionWithAutoGeneratedId(
            UUID serviceOfferingId,
            ServiceOfferingVersionDTOApi serviceOfferingVersionDTOApi)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {

        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.REFUSED);
        serviceOfferingVersionDTOApi.setServiceOfferingId(serviceOfferingId);
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .createServiceOfferingVersionWithAutoGeneratedId(serviceOfferingVersionDTOApi);

        return ResponseEntity.ok(new ServiceOfferingVersionCreateResponse(serviceOfferingVersion));
    }

    @Override
    public ResponseEntity<ServiceOfferingVersionCreateResponse> createOrUpdateServiceOfferingVersionWithId(
            UUID serviceOfferingId,
            UUID serviceOfferingVersionId,
            ServiceOfferingVersionDTOApi serviceOfferingVersionDTOApi)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {

        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.ALLOWED);
        serviceOfferingVersionDTOApi.setServiceOfferingId(serviceOfferingId);
        serviceOfferingVersionDTOApi.setId(serviceOfferingVersionId);
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .createOrUpdateServiceOfferingVersionWithId(serviceOfferingVersionDTOApi);

        return ResponseEntity.ok(new ServiceOfferingVersionCreateResponse(serviceOfferingVersion));
    }

    @Override
    public @ResponseBody ResponseEntity<Void> deleteServiceOfferingVersion(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.REFUSED);
        this.serviceOfferingVersionHandler.deleteServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<String> getServiceOfferingVersionBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var billOfMaterials = this.serviceOfferingVersionHandler.getBillOfMaterials(serviceOfferingId, serviceOfferingVersionId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=bom-" + serviceOfferingVersionId + ".cdx.json")
                .body(billOfMaterials);
    }

    @Override
    public ResponseEntity<Void> setServiceOfferingVersionBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId,
                                                                         String billOfMaterials)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.ALLOWED);
        this.serviceOfferingVersionHandler.setBillOfMaterials(serviceOfferingId, serviceOfferingVersionId, billOfMaterials);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> deleteServiceOfferingVersionBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.REFUSED);
        this.serviceOfferingVersionHandler.deleteBillOfMaterials(serviceOfferingId, serviceOfferingVersionId);
        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<Void> createOrUpdateServiceOfferingFileWithId(UUID serviceOfferingId, UUID serviceOfferingVersionId, MultipartFile file)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, MinioUploadException, MinioBucketCreateException,
            MinioRemoveObjectException, MinioObjectPathNameException, MinioBucketNameException {

        this.writeGuard.checkOffering(serviceOfferingId, ApiKey.REFUSED);
        this.serviceOfferingVersionHandler
                .createOrUpdateServiceOfferingFile(serviceOfferingId, serviceOfferingVersionId, file);

        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<InputStreamResource> getServiceOfferingFileWithId(UUID serviceOfferingId, UUID serviceOfferingVersionId, String fileName)
            throws Exception {

        var result = this.serviceOfferingVersionHandler
                .getServiceOfferingFile(serviceOfferingId, serviceOfferingVersionId, fileName);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + result.getFileName())
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_OCTET_STREAM_VALUE).body(new InputStreamResource(result.getFileStream()));
    }

}

