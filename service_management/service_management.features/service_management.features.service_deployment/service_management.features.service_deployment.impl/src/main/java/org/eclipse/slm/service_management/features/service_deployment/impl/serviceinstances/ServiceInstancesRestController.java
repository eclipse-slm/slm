package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedJobsRestController;

import tools.jackson.core.JacksonException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.AvailableServiceInstanceVersionChange;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstancesRestApi;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstancesRestApiConfig;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceHistoryEntry;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceRuntimeException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceDetails;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceGroupNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceUpdateException;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import javax.net.ssl.SSLException;
import java.util.*;

@RestController
@RequestMapping(ServiceInstancesRestApiConfig.BASE_PATH)
@Tag(name = ServiceInstancesRestApiConfig.TAG)
public class ServiceInstancesRestController implements ServiceInstancesRestApi {

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceInstanceAccessHandler serviceInstanceAccessHandler;

    private final ServiceInstanceSecrets serviceInstanceSecrets;

    @Autowired
    public ServiceInstancesRestController(ServiceInstancesHandler serviceInstancesHandler,
                                          ServiceInstanceAccessHandler serviceInstanceAccessHandler,
                                          ServiceInstanceSecrets serviceInstanceSecrets) {
        this.serviceInstanceSecrets = serviceInstanceSecrets;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceInstanceAccessHandler = serviceInstanceAccessHandler;
    }

    @Override
    public ResponseEntity<List<ServiceInstance>> getServicesOfUser() {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var serviceInstances = this.serviceInstancesHandler.getServiceInstancesOfUser(jwtAuthenticationToken);

        return ResponseEntity.ok(serviceInstances);
    }

    @Override
    public ResponseEntity<GatedServiceJob> deleteServiceInstance(
        UUID serviceInstanceId)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceOfferingVersionNotFoundException, SSLException, CapabilityServiceNotFoundException {

        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return GatedJobsRestController.acceptedOrOk(
                this.serviceInstancesHandler.deleteServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<List<AvailableServiceInstanceVersionChange>> getAvailableVersionChangesForServiceInstance(
            UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException,
            ServiceOfferingNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var availableVersionChanges = this.serviceInstancesHandler
                .getAvailableVersionChangesForServiceInstance(serviceInstanceId, jwtAuthenticationToken);

        return ResponseEntity.ok(availableVersionChanges);
    }

    @Override
    public ResponseEntity<GatedServiceJob> updateServiceInstanceToVersion(
            UUID serviceInstanceId,
            UUID targetServiceOfferingVersionId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceInstanceUpdateException, SSLException, JacksonException, ServiceOptionNotFoundException,
            InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return GatedJobsRestController.acceptedOrOk(this.serviceInstancesHandler.updateServiceInstanceToVersion(
                serviceInstanceId, targetServiceOfferingVersionId, jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<List<OfferingDependencyViolation>> checkServiceInstanceVersionChangeDependencies(
            UUID serviceInstanceId,
            UUID targetServiceOfferingVersionId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(this.serviceInstancesHandler.checkVersionChangeDependencies(serviceInstanceId,
                targetServiceOfferingVersionId, jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<List<OfferingDependencyViolation>> checkServiceInstanceRemovalDependencies(
            UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(this.serviceInstancesHandler.checkRemovalDependencies(serviceInstanceId,
                jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<List<ServiceInstanceHistoryEntry>> getHistoryOfServiceInstance(
            UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(this.serviceInstancesHandler.getHistoryOfServiceInstance(serviceInstanceId, jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<GatedServiceJob> rollbackServiceInstance(
            UUID serviceInstanceId,
            UUID targetServiceOfferingVersionId,
            String reason
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceInstanceUpdateException, JacksonException, ServiceOptionNotFoundException,
            InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return GatedJobsRestController.acceptedOrOk(this.serviceInstancesHandler.rollbackServiceInstance(
                serviceInstanceId, targetServiceOfferingVersionId, reason, jwtAuthenticationToken));
    }

    @Override
    public ResponseEntity<List<ServiceOrder>> getOrdersOfServiceInstance(
            UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        var serviceInstance = this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        var orders = this.serviceInstancesHandler.getOrdersOfServiceInstance(serviceInstanceId, jwtAuthenticationToken);
        return ResponseEntity.ok(this.serviceInstanceSecrets.mask(serviceInstance, orders));
    }

    @Override
    public ResponseEntity<ServiceInstanceDetails> getServiceInstanceDetails(
            UUID serviceInstanceId
    ) throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, ServiceInstanceRuntimeException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        var serviceInstanceDetails = this.serviceInstancesHandler
                .getServiceInstanceDetails(jwtAuthenticationToken, serviceInstanceId);

        return ResponseEntity.ok(this.serviceInstanceSecrets.mask(serviceInstanceDetails));
    }

    @Override
    public ResponseEntity<Void> setGroupsOfServiceInstance(
            UUID serviceInstanceId,
            List<UUID> groupIds
    ) throws ServiceInstanceNotFoundException, ServiceInstanceGroupNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        this.serviceInstancesHandler.setGroupsForServiceInstance(jwtAuthenticationToken, groupIds, serviceInstanceId);

        return ResponseEntity.ok().build();
    }

    @Override
    public ResponseEntity<List<org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrant>> getAccessOfServiceInstance(
            UUID serviceInstanceId) throws ServiceInstanceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(this.serviceInstanceAccessHandler.getAccess(jwtAuthenticationToken, serviceInstanceId));
    }

    @Override
    public ResponseEntity<org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrant> grantAccessToServiceInstance(
            UUID serviceInstanceId,
            org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrantRequest request)
            throws ServiceInstanceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(this.serviceInstanceAccessHandler.grant(jwtAuthenticationToken, serviceInstanceId, request));
    }

    @Override
    public ResponseEntity<Void> revokeAccessToServiceInstance(UUID serviceInstanceId, String subject)
            throws ServiceInstanceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        this.serviceInstanceAccessHandler.revoke(jwtAuthenticationToken, serviceInstanceId, subject);
        return ResponseEntity.noContent().build();
    }
}
