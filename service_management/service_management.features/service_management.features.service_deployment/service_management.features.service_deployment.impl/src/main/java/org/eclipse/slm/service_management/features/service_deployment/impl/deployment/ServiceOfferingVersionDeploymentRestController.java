package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedJobsRestController;

import tools.jackson.core.JacksonException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUserOrApiKey;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.resource_management.common.model.MatchingResourceDTO;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOfferingOrderService;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.net.ssl.SSLException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(ServiceOfferingVersionsRestApiConfig.BASE_PATH)
@Tag(name = ServiceOfferingVersionsRestApiConfig.TAG)
@AuthorizedAsSlmUserOrApiKey
public class ServiceOfferingVersionDeploymentRestController {

    private final ServiceOfferingOrderService serviceOfferingOrderHandler;

    private final OfferingDependencyChecker offeringDependencyChecker;

    private final ResourceManagementClientFactory resourceManagementClientFactory;

    public ServiceOfferingVersionDeploymentRestController(ServiceOfferingOrderService serviceOfferingOrderHandler,
                                                          OfferingDependencyChecker offeringDependencyChecker,
                                                          ResourceManagementClientFactory resourceManagementClientFactory) {
        this.serviceOfferingOrderHandler = serviceOfferingOrderHandler;
        this.offeringDependencyChecker = offeringDependencyChecker;
        this.resourceManagementClientFactory = resourceManagementClientFactory;
    }

    @RequestMapping(value = "/{serviceOfferingId}/versions/{serviceOfferingVersionId}/order", method = RequestMethod.POST)
    @Operation(summary = "Order service offering version", description = "200: the deployment job was started. "
            + "Optional ownerGroup (/userGroups/<name>) makes a shared group the owner of the instance: 400 for any "
            + "other path, 403 if the caller is not a member (admins and backend services may use any group); "
            + "without it the user owns the instance. "
            + "202: it waits for the production window of the target resource (Location: the gated job).")
    @ApiResponse(responseCode = "200", description = "The deployment job was started (no body)")
    @ApiResponse(responseCode = "202", description = "The deployment waits for the production window of the target "
            + "resource; Location: the gated job", content = @Content(schema = @Schema(implementation = GatedServiceJob.class)))
    @AuthorizedAsSlmUser
    public ResponseEntity<GatedServiceJob> orderServiceOfferingVersionById(
            @PathVariable(name = "serviceOfferingId") UUID serviceOfferingId,
            @PathVariable(name = "serviceOfferingVersionId") UUID serviceOfferingVersionId,
            @RequestBody ServiceOrder serviceOrder
    ) throws SSLException, JacksonException, ServiceOptionNotFoundException, ServiceOfferingNotFoundException,
            ServiceOfferingVersionNotFoundException, InvalidServiceOfferingDefinitionException {

        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        // Set by internal callers only (change requests, jobs started as system), never by a client
        serviceOrder.setOnBehalfOf(null);
        serviceOrder.setChangeRequestId(null);
        // Owners and operators are decided here from the requested owner group, never taken from the body
        serviceOrder.setOwners(OrderOwnerGroup.ownersOf(jwtAuthenticationToken, serviceOrder.getOwnerGroup()));
        serviceOrder.setOperators(null);
        serviceOrder.setOwnerGroup(null);
        try {
            var gated = this.serviceOfferingOrderHandler.orderServiceOfferingById(
                    serviceOfferingId,
                    serviceOfferingVersionId,
                    serviceOrder,
                    jwtAuthenticationToken);
            return GatedJobsRestController.acceptedOrOk(gated);
        } catch (CapabilityServiceNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        }
    }

    @RequestMapping(
            value = "/{serviceOfferingId}/versions/{serviceOfferingVersionId}/matching-resources",
            method = RequestMethod.GET,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(summary = "Get possible resources matching service requirements")
    @AuthorizedAsSlmUser
    public ResponseEntity<List<MatchingResourceDTO>> getResourcesMatchingServiceRequirements(
            @PathVariable(name = "serviceOfferingId") UUID serviceOfferingId,
            @PathVariable(name = "serviceOfferingVersionId") UUID serviceOfferingVersionId
    ) throws SSLException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var matchingResources = this.serviceOfferingOrderHandler
                .getCapabilityServicesMatchingServiceRequirements(serviceOfferingId, serviceOfferingVersionId, jwtAuthenticationToken);
        return ResponseEntity.ok(matchingResources);
    }

    @RequestMapping(
            value = "/{serviceOfferingId}/versions/{serviceOfferingVersionId}/dependency-check",
            method = RequestMethod.GET,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Operation(summary = "Check the dependencies of a service offering version on other service offerings for a deployment to a resource",
            description = "resourceId has to be a resource the caller may read (404 otherwise). Versions of service "
                    + "instances the caller can not access are not reported.")
    @AuthorizedAsSlmUser
    public ResponseEntity<List<OfferingDependencyViolation>> checkServiceOfferingVersionDependencies(
            @PathVariable(name = "serviceOfferingId") UUID serviceOfferingId,
            @PathVariable(name = "serviceOfferingVersionId") UUID serviceOfferingVersionId,
            @RequestParam(name = "resourceId", required = false) UUID resourceId
    ) throws ServiceOfferingVersionNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        if (resourceId != null) {
            this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        }
        var violations = this.offeringDependencyChecker.check(serviceOfferingId, serviceOfferingVersionId, resourceId,
                UserContext.fromJwt(jwtAuthenticationToken));
        return ResponseEntity.ok(violations);
    }

    /**
     * Asks the resource management with the caller's token (as ordering does for the target resource) whether the
     * caller may read the resource; unknown and inaccessible resources are both reported as not found.
     */
    private void checkResourceAccess(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        var resourceManagementClient = this.resourceManagementClientFactory
                .createWithBearerTokenAuth(KeycloakTokenUtil.getToken(jwtAuthenticationToken));
        var response = resourceManagementClient.resources()
                .checkResourceAccess(new ResourceAccessCheckRequest(List.of(resourceId)));
        var body = response == null ? null : response.getBody();
        if (body == null || body.readable() == null || !body.readable().contains(resourceId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource '" + resourceId + "' not found");
        }
    }
}
