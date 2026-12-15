package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOfferingOrderHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.UUID;

/**
 * Connects change requests to the service deployment: resolves the target when a request is created and runs the
 * operation of an approved request through the same handlers as the REST API, with the token of the person (or agent,
 * for automatic approvals) who triggered the execution. The handlers check access as usual; the
 * {@link ChangeControlGuardImpl} lets the operation pass because it runs inside {@link ChangeRequestExecutionContext}.
 */
@Component
class ChangeRequestExecutor {

    /** Outcome of starting the operation: the service instance and the ansible job, if already known. */
    record Result(UUID serviceInstanceId, String jobId) {
    }

    private final ServiceOfferingOrderHandler serviceOfferingOrderHandler;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceJobRegistry serviceJobRegistry;

    ChangeRequestExecutor(ServiceOfferingOrderHandler serviceOfferingOrderHandler,
                          ServiceInstancesHandler serviceInstancesHandler,
                          ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                          ServiceJobRegistry serviceJobRegistry) {
        this.serviceOfferingOrderHandler = serviceOfferingOrderHandler;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceJobRegistry = serviceJobRegistry;
    }

    /** Validates the request and fills target resource, service instance and versions of the entity. */
    void resolveTarget(ChangeRequestEntity entity, ChangeRequestCreateRequest request, Caller caller) {
        try {
            switch (request.action()) {
                case DEPLOY -> {
                    require(request.targetResourceId() != null, "DEPLOY needs targetResourceId");
                    require(request.deploymentCapabilityServiceId() != null, "DEPLOY needs deploymentCapabilityServiceId");
                    require(request.serviceOfferingId() != null, "DEPLOY needs serviceOfferingId");
                    require(request.toVersionId() != null, "DEPLOY needs toVersionId");
                    this.serviceOfferingVersionHandler.getServiceOfferingVersionById(request.serviceOfferingId(),
                            request.toVersionId());
                    entity.targetResourceId = request.targetResourceId();
                    entity.deploymentCapabilityServiceId = request.deploymentCapabilityServiceId();
                    entity.serviceOfferingId = request.serviceOfferingId();
                    entity.toVersionId = request.toVersionId();
                }
                case UPDATE, ROLLBACK, UNDEPLOY -> {
                    require(request.targetServiceInstanceId() != null,
                            request.action() + " needs targetServiceInstanceId");
                    if (request.action() != ChangeRequestAction.UNDEPLOY) {
                        require(request.toVersionId() != null, request.action() + " needs toVersionId");
                    }
                    var instance = this.serviceInstancesHandler.getServiceInstanceOfUser(
                            request.targetServiceInstanceId(), caller.jwt());
                    entity.targetServiceInstanceId = instance.getId();
                    entity.targetResourceId = instance.getResourceId();
                    entity.serviceOfferingId = instance.getServiceOfferingId();
                    entity.fromVersionId = instance.getServiceOfferingVersionId();
                    if (request.toVersionId() != null) {
                        this.serviceOfferingVersionHandler.getServiceOfferingVersionById(
                                instance.getServiceOfferingId(), request.toVersionId());
                        entity.toVersionId = request.toVersionId();
                    }
                }
            }
        } catch (ResponseStatusException | AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            // e.g. ServiceInstanceNotFoundException (also if not accessible), ServiceOfferingVersionNotFoundException
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, describe(e), e);
        }
    }

    /** Starts the operation of the (approved) change request; the job result arrives later. */
    /**
     * The instance must still run the version the change request was approved for (fromVersionId), otherwise the
     * approval refers to another starting point.
     */
    private void requireUnchangedSinceApproval(ChangeRequest changeRequest, Caller caller) throws Exception {
        if (changeRequest.fromVersionId() == null) {
            return;
        }
        var instance = this.serviceInstancesHandler.getServiceInstanceOfUser(changeRequest.targetServiceInstanceId(),
                caller.jwt());
        if (!changeRequest.fromVersionId().equals(instance.getServiceOfferingVersionId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service instance ["
                    + changeRequest.targetServiceInstanceId() + "] no longer runs version ["
                    + changeRequest.fromVersionId() + "] the change request was approved for");
        }
    }

    Result execute(ChangeRequest changeRequest, Caller caller) {
        var execution = new ChangeRequestExecutionContext.Execution(changeRequest.id(),
                changeRequest.targetResourceId(), changeRequest.targetServiceInstanceId());
        return ChangeRequestExecutionContext.runAs(execution, () -> {
            try {
                return switch (changeRequest.action()) {
                    case DEPLOY -> this.deploy(changeRequest, caller);
                    case UPDATE, ROLLBACK -> {
                        this.requireUnchangedSinceApproval(changeRequest, caller);
                        this.serviceInstancesHandler.updateServiceInstanceToVersion(
                                changeRequest.targetServiceInstanceId(), changeRequest.toVersionId(), caller.jwt());
                        yield this.started(ServiceJobRun.CORRELATION_TYPE_UPDATE, changeRequest.targetServiceInstanceId());
                    }
                    case UNDEPLOY -> {
                        this.serviceInstancesHandler.deleteServiceInstanceOfUser(
                                changeRequest.targetServiceInstanceId(), caller.jwt());
                        yield this.started(ServiceJobRun.CORRELATION_TYPE_UNDEPLOY,
                                changeRequest.targetServiceInstanceId());
                    }
                };
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, describe(e), e);
            }
        });
    }

    private Result deploy(ChangeRequest changeRequest, Caller caller) throws Exception {
        var serviceOrder = new ServiceOrder();
        serviceOrder.setDeploymentCapabilityServiceId(changeRequest.deploymentCapabilityServiceId());
        var values = new ArrayList<ServiceOptionValue>();
        for (var value : changeRequest.serviceOptionValues()) {
            values.add(new ServiceOptionValue(value.serviceOptionId(), value.value()));
        }
        serviceOrder.setServiceOptionValues(values);
        this.serviceOfferingOrderHandler.orderServiceOfferingById(changeRequest.serviceOfferingId(),
                changeRequest.toVersionId(), serviceOrder, caller.jwt());
        return this.started(ServiceJobRun.CORRELATION_TYPE_DEPLOY, serviceOrder.getServiceInstanceId());
    }

    private Result started(String correlationType, UUID serviceInstanceId) {
        var jobId = this.serviceJobRegistry.find(ServiceJobRun.key(correlationType, serviceInstanceId.toString()))
                .map(ServiceJobRun::getAnsibleJobId)
                .map(UUID::toString)
                .orElse(null);
        return new Result(serviceInstanceId, jobId);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    /** A message for the change request that never contains token contents (class name if no message). */
    static String describe(Throwable e) {
        if (e instanceof ResponseStatusException rse && rse.getReason() != null) {
            return rse.getReason();
        }
        var message = e.getMessage();
        return message == null || message.isBlank() || message.contains("Bearer") || message.contains("eyJ")
                ? e.getClass().getSimpleName() : message;
    }
}
