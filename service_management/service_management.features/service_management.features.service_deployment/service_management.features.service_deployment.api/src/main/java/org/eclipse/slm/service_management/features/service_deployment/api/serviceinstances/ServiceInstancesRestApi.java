package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import tools.jackson.core.JacksonException;
import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import javax.net.ssl.SSLException;
import java.util.List;
import java.util.UUID;

public interface ServiceInstancesRestApi {

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get all services of user")
    ResponseEntity<List<ServiceInstance>> getServicesOfUser();

    @RequestMapping(value = "/{serviceInstanceId}", method = RequestMethod.DELETE)
    @Operation(summary = "Delete a service instance")
    @ApiResponse(responseCode = "200", description = "The job was started (no body)")
    @ApiResponse(responseCode = "202", description = "The job waits for the production window of the resource; "
            + "Location: the gated job", content = @Content(schema = @Schema(implementation = GatedServiceJob.class)))
    ResponseEntity<GatedServiceJob> deleteServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceOfferingVersionNotFoundException, SSLException, CapabilityServiceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/versions", method = RequestMethod.GET)
    @Operation(summary = "Get available version changes for service instance")
    ResponseEntity<List<AvailableServiceInstanceVersionChange>> getAvailableVersionChangesForServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/versions", method = RequestMethod.POST)
    @Operation(summary = "Change service instance to version")
    @ApiResponse(responseCode = "200", description = "The job was started (no body)")
    @ApiResponse(responseCode = "202", description = "The job waits for the production window of the resource; "
            + "Location: the gated job", content = @Content(schema = @Schema(implementation = GatedServiceJob.class)))
    ResponseEntity<GatedServiceJob> updateServiceInstanceToVersion(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestParam(name = "targetServiceOfferingVersionId") UUID targetServiceOfferingVersionId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceInstanceUpdateException, SSLException, JacksonException, ServiceOptionNotFoundException,
            InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/versions/{targetServiceOfferingVersionId}/dependency-check",
            method = RequestMethod.GET)
    @Operation(summary = "Check the dependencies between service offerings for an update or rollback of the service "
            + "instance to a version",
            description = "Both directions: the dependencies of the target version on the instance's resource, and "
                    + "the dependent service instances the change would break (reason BREAKS_DEPENDENT). Empty if "
                    + "none is violated. The same check runs when the update or rollback is requested.")
    ResponseEntity<List<OfferingDependencyViolation>> checkServiceInstanceVersionChangeDependencies(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @PathVariable(name = "targetServiceOfferingVersionId") UUID targetServiceOfferingVersionId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/removal-dependency-check", method = RequestMethod.GET)
    @Operation(summary = "Check the dependencies between service offerings for the undeployment of the service instance",
            description = "The dependent service instances the undeployment would break (reason BREAKS_DEPENDENT). "
                    + "Empty if none is. The same check runs when the undeployment is requested.")
    ResponseEntity<List<OfferingDependencyViolation>> checkServiceInstanceRemovalDependencies(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/history", method = RequestMethod.GET)
    @Operation(summary = "Get version history of service instance (deployments, updates, rollbacks), newest first")
    ResponseEntity<List<ServiceInstanceHistoryEntry>> getHistoryOfServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/rollback", method = RequestMethod.POST)
    @Operation(summary = "Roll service instance back to a previous version (default: last successful other version)")
    @ApiResponse(responseCode = "200", description = "The job was started (no body)")
    @ApiResponse(responseCode = "202", description = "The job waits for the production window of the resource; "
            + "Location: the gated job", content = @Content(schema = @Schema(implementation = GatedServiceJob.class)))
    ResponseEntity<GatedServiceJob> rollbackServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestParam(name = "targetServiceOfferingVersionId", required = false) UUID targetServiceOfferingVersionId,
            @RequestParam(name = "reason", required = false) String reason
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceInstanceUpdateException, JacksonException, ServiceOptionNotFoundException,
            InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/orders", method = RequestMethod.GET)
    @Operation(summary = "Get orders of service instance")
    ResponseEntity<List<ServiceOrder>> getOrdersOfServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/details", method = RequestMethod.GET)
    @Operation(summary = "Get details of service instance")
    ResponseEntity<ServiceInstanceDetails> getServiceInstanceDetails(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceOfferingVersionNotFoundException, ServiceInstanceRuntimeException;

    @RequestMapping(value = "/{serviceInstanceId}/groups", method = RequestMethod.PUT)
    @Operation(summary = "Set groups for service instance")
    ResponseEntity<Void> setGroupsOfServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestBody List<UUID> groupIds
    ) throws ServiceInstanceNotFoundException, ServiceInstanceGroupNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/access", method = RequestMethod.GET)
    @Operation(summary = "Who may access the service instance and how",
            description = "Needs read access to the instance. One entry per subject with its highest level.")
    ResponseEntity<List<ServiceInstanceAccessGrant>> getAccessOfServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/access", method = RequestMethod.PUT)
    @Operation(summary = "Give a single user, client (agent, device) or group access to the service instance",
            description = "Needs owner access (or slm-admin). Sets exactly the given level for the subject (READ, "
                    + "OPERATE or OWNER), also lower than before. The last owner cannot be downgraded.")
    @ApiResponse(responseCode = "200", description = "The subject's access",
            content = @Content(schema = @Schema(implementation = ServiceInstanceAccessGrant.class)))
    @ApiResponse(responseCode = "400", description = "The subject does not exist (or the client has no service account)")
    @ApiResponse(responseCode = "409", description = "The change would leave the instance without owner")
    ResponseEntity<ServiceInstanceAccessGrant> grantAccessToServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestBody ServiceInstanceAccessGrantRequest request
    ) throws ServiceInstanceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/access", method = RequestMethod.DELETE)
    @Operation(summary = "Remove the access of a subject from the service instance",
            description = "Needs owner access (or slm-admin). subject is the policy subject as listed by GET.")
    @ApiResponse(responseCode = "204", description = "Removed")
    @ApiResponse(responseCode = "404", description = "The subject has no own access entry for the instance")
    @ApiResponse(responseCode = "409", description = "The change would leave the instance without owner")
    ResponseEntity<Void> revokeAccessToServiceInstance(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestParam(name = "subject") String subject
    ) throws ServiceInstanceNotFoundException;
}
