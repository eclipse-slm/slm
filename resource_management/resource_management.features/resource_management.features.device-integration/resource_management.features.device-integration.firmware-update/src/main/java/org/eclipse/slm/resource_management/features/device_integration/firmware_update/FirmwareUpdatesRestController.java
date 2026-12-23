package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.eclipse.slm.resource_management.features.production_windows.jobs.JobSubject;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobsRestController;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.apache.commons.io.IOUtils;
import org.eclipse.slm.aas.core.id.IdEncoder;
import org.eclipse.slm.common.minio.model.exceptions.*;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceTypeNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.exceptions.FirmwareUpdateJobNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.UpdateInformationResource;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.UpdateInformationResourceType;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping(FirmwareUpdatesRestApiConfig.BASE_PATH)
@Tag(name = FirmwareUpdatesRestApiConfig.TAG)
public class FirmwareUpdatesRestController implements FirmwareUpdatesRestApi {

    private final static Logger LOG = LoggerFactory.getLogger(FirmwareUpdatesRestController.class);

    private final FirmwareUpdateManager firmwareUpdateManager;

    private final FirmwareUpdateJobService firmwareUpdateJobService;

    private final AccessControlService accessControlService;

    public FirmwareUpdatesRestController(FirmwareUpdateManager firmwareUpdateManager,
                                         FirmwareUpdateJobService firmwareUpdateJobService,
                                         AccessControlService accessControlService,
                                         ResourceJobGuard resourceJobGuard, ResourceJobGate resourceJobGate) {
        this.firmwareUpdateManager = firmwareUpdateManager;
        this.firmwareUpdateJobService = firmwareUpdateJobService;
        this.accessControlService = accessControlService;
        this.resourceJobGuard = resourceJobGuard;
        this.resourceJobGate = resourceJobGate;
    }

    private final ResourceJobGuard resourceJobGuard;

    private final ResourceJobGate resourceJobGate;

    /**
     * The firmware update jobs of a resource are only visible to and controllable by users with access to the
     * resource. {@link FirmwareUpdateJobService} itself does not check access, because it is also used by system
     * flows (e.g. rollouts) that act with a service token.
     */
    private void checkResourceAccess(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        if (!this.accessControlService.hasAccess(
                AccessControlObjectType.RESOURCE, resourceId, UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    /** For the lists of jobs, which only show something. */
    private void checkResourceReadable(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        if (!this.accessControlService.hasAccess(
                AccessControlObjectType.RESOURCE, resourceId, UserContext.fromJwt(jwtAuthenticationToken),
                AccessMode.READ)) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    /** Access to the resource, and the job has to belong to it: the job id alone must not reach other resources. */
    private void checkJobOfResource(UUID resourceId, UUID firmwareUpdateJobId,
                                    JwtAuthenticationToken jwtAuthenticationToken) {
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        var jobOfResource = this.firmwareUpdateJobService.getFirmwareUpdateJobsOfResource(resourceId).stream()
                .anyMatch(job -> firmwareUpdateJobId.equals(job.getId()));
        if (!jobOfResource) {
            throw new FirmwareUpdateJobNotFoundException(firmwareUpdateJobId);
        }
    }

    private String softwareNameplateOf(UUID resourceId, UUID firmwareUpdateJobId) {
        return this.firmwareUpdateJobService.getFirmwareUpdateJobsOfResource(resourceId).stream()
                .filter(job -> firmwareUpdateJobId.equals(job.getId())).findFirst()
                .orElseThrow(() -> new FirmwareUpdateJobNotFoundException(firmwareUpdateJobId))
                .getSoftwareNameplateId();
    }

    /** With the versions, so that the approvers see more than the id of a submodel. */
    private JobSubject subjectOf(UUID resourceId, String softwareNameplateId, String name, JwtAuthenticationToken jwt) {
        var information = this.firmwareUpdateManager.getUpdateInformationOfResource(resourceId, jwt);
        var target = information.getAvailableFirmwareVersions().stream()
                .filter(version -> softwareNameplateId.equals(version.getSoftwareNameplateSubmodelId())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Firmware '" + softwareNameplateId + "' is not available for the resource"));
        return new JobSubject(name, softwareNameplateId, information.getCurrentFirmwareVersion().getVersion(),
                target.getVersion());
    }

    @Override
    public ResponseEntity<UpdateInformationResource> getUpdateInformationOfResource(UUID resourceId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var updateInformation = this.firmwareUpdateManager.getUpdateInformationOfResource(resourceId, jwtAuthenticationToken);

        return ResponseEntity.ok(updateInformation);
    }

    @Override
    public ResponseEntity<UpdateInformationResourceType> getUpdateInformationOfResourceType(String resourceTypeName
    ) throws ResourceTypeNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var updateInformation = this.firmwareUpdateManager.getUpdateInformationOfResourceType(resourceTypeName, jwtAuthenticationToken);

        return ResponseEntity.ok(updateInformation);
    }

    @Override
    public ResponseEntity<byte[]> getUpdateFileOfSoftwareNameplate(String softwareNameplateIdBase64Encoded, String fileName) throws IOException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var softwareNameplateId = new String(Base64.getDecoder().decode(softwareNameplateIdBase64Encoded));
        var fileInputStream = this.firmwareUpdateManager.getUpdateFileOfSoftwareNameplateByFileName(
                softwareNameplateId,
                fileName,
                jwtAuthenticationToken
        );

        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"" + fileName + "\"")
                .body(IOUtils.toByteArray(fileInputStream));
    }

    @Override
    public void addOrUpdateFirmwareUpdateFile(String softwareNameplateIdBase64Encoded, MultipartFile firmwareUpdateFile)
            throws MinioUploadException, MinioObjectPathNameException, MinioBucketNameException, MinioBucketCreateException, MinioRemoveObjectException {
        firmwareUpdateManager.addOrUpdateFirmwareUpdateFile(softwareNameplateIdBase64Encoded, firmwareUpdateFile);
    }

    @Override
    public void deleteFirmwareUpdateFile(String softwareNameplateIdBase64Encoded)
            throws MinioObjectPathNameException, MinioBucketNameException, MinioRemoveObjectException {
        firmwareUpdateManager.deleteFirmwareUpdateFile(softwareNameplateIdBase64Encoded);
    }

    @Override
    public void downloadFirmwareUpdateFileFromVendor(String softwareNameplateIdBase64Encoded) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var softwareNameplateId = IdEncoder.decode(softwareNameplateIdBase64Encoded);

        firmwareUpdateManager.downloadFirmwareUpdateFileFromVendor(softwareNameplateId, jwtAuthenticationToken);
    }

    @Override
    public ResponseEntity<List<FirmwareUpdateJob>> getFirmwareUpdateJobsOfResource(UUID resourceId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkResourceReadable(resourceId, jwtAuthenticationToken);
        var firmwareUpdateJobs = this.firmwareUpdateJobService.getFirmwareUpdateJobsOfResource(resourceId);

        return ResponseEntity.ok(firmwareUpdateJobs);
    }

    @Override
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    public ResponseEntity<GatedResourceJob> startFirmwareUpdateOnResource(UUID resourceId, String softwareNameplateIdBase64Encoded
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var accessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var userId = KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken);
        var softwareNameplateId = IdEncoder.decode(softwareNameplateIdBase64Encoded);
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.FIRMWARE_UPDATE, resourceId);
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(resourceId, softwareNameplateId, "Firmware", jwtAuthenticationToken),
                new GatedFirmwareUpdateJobHandler.Request(softwareNameplateId, null),
                jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }

        this.firmwareUpdateJobService.initFirmwareUpdate(resourceId, softwareNameplateId, userId, accessToken);
        return ResponseEntity.ok().build();
    }

    @Override
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    public ResponseEntity<GatedResourceJob> activateFirmwareUpdateOnResource(UUID resourceId, UUID firmwareUpdateJobId
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkJobOfResource(resourceId, firmwareUpdateJobId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.FIRMWARE_UPDATE, resourceId);
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(resourceId, this.softwareNameplateOf(resourceId, firmwareUpdateJobId),
                        "Activate prepared firmware", jwtAuthenticationToken),
                new GatedFirmwareUpdateJobHandler.Request(null, firmwareUpdateJobId),
                jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }

        this.firmwareUpdateJobService.activateFirmwareUpdate(firmwareUpdateJobId);
        return ResponseEntity.ok().build();
    }

    @Override
    @AuthorizedAsSlmOperator
    public void cancelFirmwareUpdateOnResource(UUID resourceId, UUID firmwareUpdateJobId
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkJobOfResource(resourceId, firmwareUpdateJobId, jwtAuthenticationToken);

        this.firmwareUpdateJobService.cancelFirmwareUpdate(firmwareUpdateJobId);
    }

    @Override
    public void assignFirmwareUpdateCredentialToResource(UUID resourceId, UUID credentialId) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        this.firmwareUpdateManager.assignFirmwareUpdateCredentialToResource(resourceId, credentialId, userAccessToken);
    }

    @Override
    public void unassignFirmwareUpdateCredentialFromResource(UUID resourceId, UUID credentialId, boolean deleteIfOrphaned) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var userAccessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        this.firmwareUpdateManager.unassignFirmwareUpdateCredentialFromResource(resourceId, credentialId, userAccessToken, deleteIfOrphaned);
    }

}
