package org.eclipse.slm.resource_management.features.device_integration.discovery;

import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverInfo;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverRegistryClient;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.exceptions.DriverNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.discovery.api.DeleteDiscoveredResourcesRequest;
import org.eclipse.slm.resource_management.features.device_integration.discovery.api.DiscoveryJobStartedResponse;
import org.eclipse.slm.resource_management.features.device_integration.discovery.api.IgnoreDiscoveredResourcesRequest;
import org.eclipse.slm.resource_management.features.device_integration.discovery.api.OnboardingRequest;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveredResourceDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveryJobDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.exceptions.DiscoveryJobNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/resources/discovery")
@Tag(name = "Discovery")
public class DiscoveryRestController {

    private final DriverRegistryClient driverRegistryClient;

    private final DiscoveryService discoveryService;

    public DiscoveryRestController(DriverRegistryClient driverRegistryClient,
                                   DiscoveryService discoveryService) {
        this.driverRegistryClient = driverRegistryClient;
        this.discoveryService = discoveryService;
    }

    @RequestMapping(value = "/jobs", method = RequestMethod.GET)
    public ResponseEntity<Collection<DiscoveryJobDTO>> getDiscoveryJobs() {
        return ResponseEntity.ok(this.discoveryService.getDiscoveryJobs());
    }

    @RequestMapping(value = "/jobs/{discoveryJobId}", method = RequestMethod.GET)
    public ResponseEntity<DiscoveryJobDTO> getDiscoveryJob(@PathVariable(name = "discoveryJobId") UUID discoveryJobId)
            throws DiscoveryJobNotFoundException {
        return ResponseEntity.ok(this.discoveryService.getDiscoveryJob(discoveryJobId));
    }

    @RequestMapping(value = "/jobs/{discoveryJobId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> deleteDiscoveryJob(@PathVariable(name = "discoveryJobId") UUID discoveryJobId)
            throws DiscoveryJobNotFoundException {
        this.discoveryService.deleteDiscoveryJob(discoveryJobId);
        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/drivers", method = RequestMethod.GET)
    public ResponseEntity<List<DriverInfo>> getRegisteredDrivers() {
        var driverInfos = this.driverRegistryClient.getRegisteredDrivers();

        return ResponseEntity.ok(driverInfos);
    }

    @RequestMapping(value = "/drivers/{driverId}/discover", method = RequestMethod.POST)
    @AuthorizedAsSlmOperator
    public ResponseEntity<DiscoveryJobStartedResponse> discover(@PathVariable(name = "driverId") String driverId,
                                                                @RequestBody DiscoveryRequest discoveryRequest)
            throws DriverNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var discoveryJobId = this.discoveryService.discover(jwtAuthenticationToken, driverId, discoveryRequest);

        var response = new DiscoveryJobStartedResponse(discoveryJobId);

        return ResponseEntity.ok(response);
    }

    @RequestMapping(value = "/inbox", method = RequestMethod.GET)
    public ResponseEntity<Collection<DiscoveredResourceDTO>> getDiscoveredResources(
            @Parameter(description = "One entry per device, the result of the most recent job")
            @RequestParam(name = "removeDuplicate", required = false, defaultValue = "false") boolean removeDuplicate,
            @Parameter(description = "Only the results of the latest completed job of each driver")
            @RequestParam(name = "onlyLatestJobs", required = false, defaultValue = "false") boolean onlyLatestJobs,
            @RequestParam(name = "includeIgnored", required = false, defaultValue = "false") boolean includeIgnored,
            @RequestParam(name = "includedOnboarded", required = false, defaultValue = "false") boolean includedOnboarded
    ) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var discoveredResources = this.discoveryService.getDiscoveredResources(jwtAuthenticationToken, removeDuplicate,
                onlyLatestJobs, includeIgnored, includedOnboarded);

        return ResponseEntity.ok(discoveredResources);
    }

    @RequestMapping(value = "/inbox/onboard", method = RequestMethod.POST)
    public ResponseEntity<Void> onboardDiscoveredResources(@RequestBody OnboardingRequest onboardingRequest
    ) throws Exception {
        for(var resultId : onboardingRequest.getResultIds()) {
            this.discoveryService.onboard(resultId, onboardingRequest.getFullPathOwnerUserGroupId());
        }

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/inbox/ignore", method = RequestMethod.POST)
    @Operation(summary = "Ignore the devices of discovery results, or show them again",
            description = "Hides the devices in the results of all discovery jobs, including jobs that run later. "
                    + "Unknown result ids are skipped.")
    public ResponseEntity<Void> ignoreDiscoveredResources(@RequestBody IgnoreDiscoveredResourcesRequest request) {
        this.discoveryService.ignore(request.getResultIds(), request.getIgnored());

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/inbox/delete", method = RequestMethod.POST)
    @Operation(summary = "Delete discovery results",
            description = "Deletes results from the inbox without deleting their discovery jobs. With allOccurrences "
                    + "(default) the devices are removed from the results of all jobs.")
    public ResponseEntity<Void> deleteDiscoveredResources(@RequestBody DeleteDiscoveredResourcesRequest request) {
        this.discoveryService.deleteDiscoveredResources(request.getResultIds(), request.getAllOccurrences());

        return ResponseEntity.ok().build();
    }
}

