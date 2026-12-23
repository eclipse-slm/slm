package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.features.production_windows.jobs.JobSubject;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobsRestController;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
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

    private final ResourceJobGate resourceJobGate;

    private final CapabilitiesManager capabilitiesManager;

    @Autowired
    public CapabilityJobsRestController(CapabilityJobService capabilityJobService, ResourceJobGuard resourceJobGuard,
                                        AccessControlService accessControlService, ResourceJobGate resourceJobGate,
                                        CapabilitiesManager capabilitiesManager) {
        this.capabilityJobService = capabilityJobService;
        this.resourceJobGuard = resourceJobGuard;
        this.accessControlService = accessControlService;
        this.resourceJobGate = resourceJobGate;
        this.capabilitiesManager = capabilitiesManager;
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

    /** For the lists of jobs, which only show something. */
    private void checkResourceReadable(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ResourceNotFoundException {
        if (!this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId,
                UserContext.fromJwt(jwtAuthenticationToken),
                AccessMode.READ)) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    private JobSubject subjectOf(UUID capabilityId) {
        var capability = this.capabilitiesManager.getCapabilityByIdOrThrow(capabilityId);
        return JobSubject.of(capability.getName(), capabilityId.toString());
    }

    @RequestMapping(value = "/{resourceId}/capabilities/jobs", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get capability jobs of resource")
    public ResponseEntity<List<CapabilityJobDTO>> getCapabilityJobsOfResource(@PathVariable(name = "resourceId") UUID resourceId)
            throws ResourceNotFoundException {
        this.checkResourceReadable(resourceId,
                (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        var capabilityJobsOfResource = this.capabilityJobService.getCapabilityJobsOfResource(resourceId);
        var dtos = CapabilityJobMapper.INSTANCE.toDtoList(capabilityJobsOfResource);

        return ResponseEntity.ok(dtos);
    }

    @RequestMapping(value = "/{resourceId}/capabilities", method = RequestMethod.PUT)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Install capability on resource")
    public ResponseEntity<GatedResourceJob> installCapabilityOnDevice(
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
        var operation = ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, resourceId);
        if (skipInstall) { // no job runs on the resource
            this.resourceJobGuard.check(operation);
        } else {
            var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                    () -> this.subjectOf(capabilityId), new GatedCapabilityJobHandler.Request(capabilityId,
                    forceInstall, fullPathOwnerGroupId, configParameters), jwtAuthenticationToken);
            if (gated.isPresent()) {
                return GatedResourceJobsRestController.accepted(gated.get());
            }
        }

        this.capabilityJobService.initCapabilityJob(jwtAuthenticationToken, resourceId, capabilityId, skipInstall, configParameters, forceInstall, fullPathOwnerGroupId);

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value="/{resourceId}/capabilities", method = RequestMethod.DELETE)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Uninstall capability from resource")
    public ResponseEntity<GatedResourceJob> removeCapabilityFromDevice(
            @PathVariable(name = "resourceId")           UUID resourceId,
            @RequestParam(name = "capabilityId")      UUID capabilityId
    ) throws Exception {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.CAPABILITY_UNINSTALL, resourceId);
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(capabilityId), GatedCapabilityJobHandler.Request.uninstall(capabilityId),
                jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }

        this.capabilityJobService.uninstallCapability(jwtAuthenticationToken, resourceId, capabilityId);

        return ResponseEntity.ok().build();
    }

}
