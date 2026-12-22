package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.access.OwnerGroupCheck;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/resources")
@Tag(name = "Capabilities")
public class CapabilityJobsRestController {
    private final static Logger LOG = LoggerFactory.getLogger(CapabilityJobsRestController.class);

    private final CapabilityJobService capabilityJobService;

    private final ResourceJobGuard resourceJobGuard;

    private final AccessControlService accessControlService;

    @Autowired
    public CapabilityJobsRestController(CapabilityJobService capabilityJobService, ResourceJobGuard resourceJobGuard,
                                        AccessControlService accessControlService) {
        this.capabilityJobService = capabilityJobService;
        this.resourceJobGuard = resourceJobGuard;
        this.accessControlService = accessControlService;
    }

    /**
     * Inaccessible resources are reported like missing ones (404), before the job guard answers, so that neither
     * their existence nor their change control setting is confirmed.
     */
    private void checkResourceAccess(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ResourceNotFoundException {
        if (!this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId,
                UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    @RequestMapping(value = "/{resourceId}/capabilities/jobs", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get capability jobs of resource")
    public ResponseEntity<List<CapabilityJobDTO>> getCapabilityJobsOfResource(@PathVariable(name = "resourceId") UUID resourceId)
            throws ResourceNotFoundException {
        this.checkResourceAccess(resourceId,
                (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        var capabilityJobsOfResource = this.capabilityJobService.getCapabilityJobsOfResource(resourceId);
        var dtos = CapabilityJobMapper.INSTANCE.toDtoList(capabilityJobsOfResource);

        return ResponseEntity.ok(dtos);
    }

    @RequestMapping(value = "/{resourceId}/capabilities", method = RequestMethod.PUT)
    @AuthorizedAsSlmOperator
    @Operation(summary = "Install capability on resource")
    public ResponseEntity installCapabilityOnDevice(
            @PathVariable(name = "resourceId")                                                   UUID resourceId,
            @RequestParam(name = "capabilityId")                                                 UUID capabilityId,
            @RequestParam(name = "skipInstall", required = false, defaultValue = "false")        boolean skipInstall,
            @RequestParam(name = "forceInstall", required = false, defaultValue = "false")       boolean forceInstall,
            @RequestParam(name = "fullPathOwnerGroupId", required = true)                        String fullPathOwnerGroupId,
            @RequestBody Map<String, String> configParameters
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        OwnerGroupCheck.checkOwnerGroup(jwtAuthenticationToken, fullPathOwnerGroupId);
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        this.resourceJobGuard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, resourceId));

        this.capabilityJobService.initCapabilityJob(jwtAuthenticationToken, resourceId, capabilityId, skipInstall, configParameters, forceInstall, fullPathOwnerGroupId);

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value="/{resourceId}/capabilities", method = RequestMethod.DELETE)
    @AuthorizedAsSlmOperator
    @Operation(summary = "Uninstall capability from resource")
    public ResponseEntity removeCapabilityFromDevice(
            @PathVariable(name = "resourceId")           UUID resourceId,
            @RequestParam(name = "capabilityId")      UUID capabilityId
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        this.resourceJobGuard.check(ResourceOperation.of(ResourceJobKind.CAPABILITY_UNINSTALL, resourceId));

        this.capabilityJobService.uninstallCapability(jwtAuthenticationToken, resourceId, capabilityId);

        return ResponseEntity.ok().build();
    }

}
