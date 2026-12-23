package org.eclipse.slm.resource_management.features.importer;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.platform_management.features.credentials_management.api.CredentialCreateRequest;
import org.eclipse.slm.platform_management.service.client.PlatformManagementClientFactory;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.location.Location;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessCreateDTO;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityAlreadyInstalledException;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import org.eclipse.slm.common.access.UserContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class ImporterService {

    private final static Logger LOG = LoggerFactory.getLogger(ImporterService.class);

    private final ResourcesManager resourcesManager;

    private final CapabilityJobService capabilityJobService;

    private final LocationHandler locationHandler;

    private final ResourcesSubmodelManager resourcesSubmodelManager;

    private final RemoteAccessManager remoteAccessManager;

    private final PlatformManagementClientFactory platformManagementClientFactory;

    public ImporterService(ResourcesManager resourcesManager,
                           CapabilityJobService capabilityJobService,
                           LocationHandler locationHandler,
                           ResourcesSubmodelManager resourcesSubmodelManager,
                           RemoteAccessManager remoteAccessManager,
                           PlatformManagementClientFactory platformManagementClientFactory) {
        this.resourcesManager = resourcesManager;
        this.capabilityJobService = capabilityJobService;
        this.locationHandler = locationHandler;
        this.resourcesSubmodelManager = resourcesSubmodelManager;
        this.remoteAccessManager = remoteAccessManager;
        this.platformManagementClientFactory = platformManagementClientFactory;
    }

    public ImportDefinition getImportDefinition(MultipartFile importFile) {
        try {
            var importFileInputStream = new BufferedInputStream(importFile.getInputStream());

            ImportDefinition importDefinition;
            if (importFile.getOriginalFilename().contains(".xlsx")) {
                var excelImporter = new ExcelImporter();
                importDefinition = excelImporter.importExcel(importFileInputStream);
            } else if (importFile.getOriginalFilename().contains(".zip")) {
                var zipImporter = new ZipImporter();
                importDefinition = zipImporter.importZip(importFileInputStream);
            } else {
                throw new ResourceManagementImportBadRequestException("Unsupported file type. Only .xlsx and .zip are supported.");
            }

            return importDefinition;
        } catch (ResourceManagementImportBadRequestException e) {
            LOG.warn("Import of file '{}' rejected: {}", importFile.getOriginalFilename(), e.getMessage());
            throw e;
        } catch (Exception e) {
            LOG.error("Failed to read import file '{}'", importFile.getOriginalFilename(), e);
            throw new ResourceManagementImportBadRequestException(
                    "Failed to read import file '" + importFile.getOriginalFilename() + "': " + describe(e), e);
        }
    }

    public void importDevices(JwtAuthenticationToken jwtAuthenticationToken, ImportDefinition importDefinition, String fullPathOwnerGroupId) {
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var platformManagementClientUser = this.platformManagementClientFactory.create(userAccessToken);

        for (var location : this.changedLocations(jwtAuthenticationToken, importDefinition)) {
            this.locationHandler.addLocation(location);
        }

        for (var device : importDefinition.getDevices()) {
            try {
                var addedResource = this.resourcesManager.createResource(
                        device.resourceId,
                        device.assetId,
                        device.hostname,
                        device.ipAddress,
                        device.firmwareVersion,
                        null,
                        new DigitalNameplateV3(),
                        fullPathOwnerGroupId);

                if (device.connectionPort != null
                        && device.connectionType != null
                        && device.username != null
                        && device.password != null) {

                    var credential = new Credential(UUID.randomUUID(), "",List.of(), new CredentialDataUsernamePassword(device.username, device.password));
                    var credentialCreateRequest = new CredentialCreateRequest(List.of(), credential, fullPathOwnerGroupId);
                    platformManagementClientUser.credentials().createOrUpdateCredential(credential.getId(), credentialCreateRequest);

                    this.remoteAccessManager.addRemoteAccessForResource(
                            device.resourceId,
                            new RemoteAccessCreateDTO(fullPathOwnerGroupId, credential.getId(), null, device.connectionPort, device.connectionType),
                            userAccessToken
                    );

                }

                if (device.locationId != null) {
                    // System access on purpose: the resource was created by this import just above, and its owner
                    // group is the one chosen for the import, which need not be a group of the importing user.
                    this.resourcesManager.setLocationOfResource(addedResource.getId(), device.locationId, new UserContext(java.util.Set.of(), true, userAccessToken));
                }
            } catch (ResponseStatusException e) {
                LOG.warn("Import of device '{}' (resource '{}') rejected: {}", device.hostname, device.resourceId, e.getReason());
                throw e;
            } catch (Exception e) {
                LOG.error("Failed to import device '{}' (resource '{}')", device.hostname, device.resourceId, e);
                throw new ResourceManagementImportRuntimeException(
                        "Failed to import device '" + device.hostname + "' (resource '" + device.resourceId + "'): "
                                + describe(e), e);
            }
        }
    }

    /**
     * The locations of the import which do not exist yet or have another name.
     *
     * @throws ResponseStatusException 403 if there are any and the user is not an administrator: only administrators
     *                                 manage locations, see {@code LocationRestController}
     */
    private List<Location> changedLocations(JwtAuthenticationToken jwtAuthenticationToken, ImportDefinition importDefinition) {
        var names = this.locationHandler.getLocations().stream()
                .collect(Collectors.toMap(Location::getId, Location::getName));
        var changed = importDefinition.getLocations().entrySet().stream()
                .filter(location -> location.getValue() == null
                        || !location.getValue().strip().equals(names.get(location.getKey())))
                .map(location -> new Location(location.getKey(), location.getValue() == null ? "" : location.getValue()))
                .toList();
        if (!changed.isEmpty() && !UserContext.fromJwt(jwtAuthenticationToken).isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only administrators may add or rename locations. New or renamed in the file: "
                            + changed.stream().map(Location::getName).sorted().collect(Collectors.joining(", ")));
        }
        return changed;
    }

    public void importAasxFiles(JwtAuthenticationToken jwtAuthenticationToken, ImportDefinition importDefinition) {
        // AASX files may only target resources of this import or resources the user has access to
        var resourceIdsOfImport = importDefinition.getDevices().stream()
                .map(device -> device.resourceId)
                .collect(Collectors.toSet());
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        for (var aasxFilesEntry : importDefinition.getAasxFiles().entrySet()) {
            var resourceId = aasxFilesEntry.getKey();
            if (!resourceIdsOfImport.contains(resourceId)
                    && this.resourcesManager.getResourceById(resourceId, userContext).isEmpty()) {
                var message = "AASX files for resource '" + resourceId + "', which is neither part of the import nor accessible";
                LOG.warn("Import rejected: {}", message);
                throw new ResourceManagementImportBadRequestException(message);
            }
            for (var aasxFile : aasxFilesEntry.getValue()) {
                try {
                    this.resourcesSubmodelManager.addSubmodelsFromAASX(ResourceAas.createAasIdFromResourceId(resourceId), aasxFile);
                } catch (InvalidFormatException | DeserializationException e) {
                    LOG.warn("Invalid AASX file for resource '{}': {}", resourceId, describe(e), e);
                    throw new ResourceManagementImportBadRequestException(
                            "Invalid AASX file for resource '" + resourceId + "': " + describe(e), e);
                } catch (Exception e) {
                    LOG.error("Failed to import AASX file for resource '{}'", resourceId, e);
                    throw new ResourceManagementImportRuntimeException(
                            "Failed to import AASX file for resource '" + resourceId + "': " + describe(e), e);
                }
            }
        }
    }

    public void importCapabilities(JwtAuthenticationToken jwtAuthenticationToken, ImportDefinition importDefinition, boolean forceInstall, String fullPathOwnerGroupId) {
        for (var device : importDefinition.getDevices()) {
            for (var capability : device.capabilities) {
                try {
                    this.capabilityJobService.initCapabilityJob(jwtAuthenticationToken, device.resourceId, capability.getCapabilityId(), capability.isSkipInstall(), Map.of(), forceInstall, fullPathOwnerGroupId);
                } catch (CapabilityAlreadyInstalledException e) {
                    LOG.info("Capability {} already installed for resource '{}'", capability.getCapabilityId(), device.resourceId);
                } catch (Exception e) {
                    LOG.error("Failed to install capability {} for resource '{}': {}", capability.getCapabilityId(), device.resourceId, e.getMessage());
                }
            }
        }
    }

    /** Message of {@code e} for the response body; falls back to the exception type when it has no message. */
    static String describe(Throwable e) {
        var message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
