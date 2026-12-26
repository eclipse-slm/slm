package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOfferingOrderHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Action handler for DEPLOY, UPDATE, ROLLBACK and UNDEPLOY of single service instances: resolves the target with the
 * rights of the requester and runs the operation through the same handlers as the REST API, with the identity it is
 * given (the SLM's slm-system). The {@link ChangeControlGuardImpl} lets the operation pass because it runs inside the
 * execution scope of the change request.
 */
@Component
class ServiceChangeRequestActionHandler implements ChangeRequestActionHandler {

    /** Type of the evidence the SLM records from the post-deployment checks of a version. */
    static final String EVIDENCE_POST_DEPLOYMENT_CHECK = "POST_DEPLOYMENT_CHECK";

    private final ServiceOfferingOrderHandler serviceOfferingOrderHandler;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceJobRegistry serviceJobRegistry;

    private final ObjectProvider<VersionContentHash> versionContentHash;

    private final ResourceAccess resourceAccess;

    private static final Logger LOG = LoggerFactory.getLogger(ServiceChangeRequestActionHandler.class);

    private GatedServiceJobJpaRepository gatedJobs;

    @Autowired(required = false)
    void setGatedJobs(GatedServiceJobJpaRepository gatedJobs) {
        this.gatedJobs = gatedJobs;
    }

    ServiceChangeRequestActionHandler(ServiceOfferingOrderHandler serviceOfferingOrderHandler,
                                      ServiceInstancesHandler serviceInstancesHandler,
                                      ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                                      ServiceJobRegistry serviceJobRegistry,
                                      ObjectProvider<VersionContentHash> versionContentHash,
                                      ResourceAccess resourceAccess) {
        this.serviceOfferingOrderHandler = serviceOfferingOrderHandler;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceJobRegistry = serviceJobRegistry;
        this.versionContentHash = versionContentHash;
        this.resourceAccess = resourceAccess;
    }

    @Override
    public boolean supports(ChangeRequestAction action) {
        return action == ChangeRequestAction.DEPLOY || action == ChangeRequestAction.UPDATE
                || action == ChangeRequestAction.ROLLBACK || action == ChangeRequestAction.UNDEPLOY;
    }

    @Override
    public ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester) {
        var jwt = jwt(requester);
        try {
            if (request.action() == ChangeRequestAction.DEPLOY) {
                require(request.targetResourceId() != null, "DEPLOY needs targetResourceId");
                require(request.deploymentCapabilityServiceId() != null, "DEPLOY needs deploymentCapabilityServiceId");
                require(request.serviceOfferingId() != null, "DEPLOY needs serviceOfferingId");
                require(request.toVersionId() != null, "DEPLOY needs toVersionId");
                this.serviceOfferingVersionHandler.getServiceOfferingVersionById(request.serviceOfferingId(),
                        request.toVersionId());
                return new ResolvedTarget(request.targetResourceId(), null, null, List.of(request.targetResourceId()),
                        List.of(), request.serviceOfferingId(), request.deploymentCapabilityServiceId(), null,
                        request.toVersionId());
            }
            require(request.targetServiceInstanceId() != null, request.action() + " needs targetServiceInstanceId");
            if (request.action() != ChangeRequestAction.UNDEPLOY) {
                require(request.toVersionId() != null, request.action() + " needs toVersionId");
            }
            require(request.action() == ChangeRequestAction.UPDATE || request.serviceOptionValues() == null
                    || request.serviceOptionValues().isEmpty(), request.action() + " cannot change service options");
            // proposing a change to an instance needs operate access (read access is not enough)
            var instance = this.serviceInstancesHandler.getServiceInstanceOfUser(request.targetServiceInstanceId(),
                    jwt, org.eclipse.slm.common.access.AccessMode.EXECUTE);
            if (request.toVersionId() != null) {
                var version = this.serviceOfferingVersionHandler.getServiceOfferingVersionById(
                        instance.getServiceOfferingId(), request.toVersionId());
                ServiceUpdateHandler.requireChangeableOptions(version, optionValues(request.serviceOptionValues()));
                // Dependencies between service offerings: with ENFORCE a change that would be rejected on execution is
                // not proposed (409); with WARN it is only logged
                this.serviceInstancesHandler.enforceVersionChangeDependencies(instance, version, jwt);
            } else if (request.action() == ChangeRequestAction.UNDEPLOY) {
                this.serviceInstancesHandler.enforceRemovalDependencies(instance, jwt);
            }
            return new ResolvedTarget(instance.getResourceId(), instance.getId(), null,
                    List.of(instance.getResourceId()), List.of(instance.getId()), instance.getServiceOfferingId(),
                    null, instance.getServiceOfferingVersionId(), request.toVersionId());
        } catch (ResponseStatusException | AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            // e.g. ServiceInstanceNotFoundException (also if not accessible), ServiceOfferingVersionNotFoundException
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, describe(e), e);
        }
    }

    @Override
    public String contentHash(ChangeRequest cr) {
        var content = new StringBuilder()
                .append("action=").append(cr.action())
                .append("\nresource=").append(cr.targetResourceId())
                .append("\ninstance=").append(cr.targetServiceInstanceId())
                .append("\ncapabilityService=").append(cr.deploymentCapabilityServiceId())
                .append("\noffering=").append(cr.serviceOfferingId())
                .append("\nfromVersion=").append(cr.fromVersionId())
                .append("\ntoVersion=").append(cr.toVersionId());
        if (cr.toVersionId() != null) {
            var versionHash = cr.serviceOfferingId() == null ? java.util.Optional.<String>empty()
                    : this.versionContentHash.stream().findFirst()
                            .flatMap(h -> h.hashOf(cr.serviceOfferingId(), cr.toVersionId()));
            if (versionHash.isEmpty()) {
                return null;   // the content of the version cannot be fixed: the change cannot be executed
            }
            content.append("\nversionContent=").append(versionHash.get());
        }
        var options = new ArrayList<>(cr.serviceOptionValues() == null ? List.<ServiceOptionValueInput>of()
                : cr.serviceOptionValues());
        options.sort(Comparator.comparing(o -> Objects.toString(o.serviceOptionId())));
        for (var option : options) {
            content.append("\noption.").append(option.serviceOptionId()).append('=').append(option.value());
        }
        return sha256(content.toString());
    }

    /**
     * Content of the version before (the instance's current version; empty for a new instance) against the target
     * version, as unified diff of the canonical JSON the content hash is built from. Null without a target version
     * (undeploy, rollout) or if the content of a version cannot be read.
     */
    @Override
    public String diff(ChangeRequest cr) {
        if (cr.toVersionId() == null || cr.serviceOfferingId() == null
                || cr.toVersionId().equals(cr.fromVersionId())) {
            return null;
        }
        var contents = this.versionContentHash.stream().findFirst();
        if (contents.isEmpty()) {
            return null;
        }
        var to = contents.get().contentOf(cr.serviceOfferingId(), cr.toVersionId(), cr.fromVersionId());
        if (to.isEmpty()) {
            return null;
        }
        String from = null;
        if (cr.fromVersionId() != null) {
            var before = contents.get().contentOf(cr.serviceOfferingId(), cr.fromVersionId(), null);
            if (before.isEmpty()) {
                return null;
            }
            from = before.get();
        }
        var diff = LineDiff.unified(cr.fromVersionId() == null ? "/dev/null" : "version " + cr.fromVersionId(), from,
                "version " + cr.toVersionId(), to.get());
        return diff.isEmpty() ? null : diff;
    }

    @Override
    public java.util.Set<String> secretOptionIds(ChangeRequestCreateRequest request, ResolvedTarget target) {
        if (request.serviceOptionValues() == null || request.serviceOptionValues().isEmpty()) {
            return java.util.Set.of();
        }
        try {
            // of the resolved offering: for an existing instance the request need not name it. Secret in the current
            // version counts as well, its value is shown as old value.
            var secret = new java.util.HashSet<String>();
            for (var versionId : java.util.Arrays.asList(target.toVersionId(), target.fromVersionId())) {
                if (versionId == null) {
                    continue;
                }
                var version = this.serviceOfferingVersionHandler.getServiceOfferingVersionById(
                        target.serviceOfferingId(), versionId);
                for (var category : version.getServiceOptionCategories()) {
                    for (var option : category.getServiceOptions()) {
                        if (option.getValueType() == ServiceOptionValueType.PASSWORD) {
                            secret.add(option.getId());
                        }
                    }
                }
            }
            return secret;
        } catch (Exception e) {
            // unknown version: resolve() rejects it; to be safe, treat every option as secret
            var all = new java.util.HashSet<String>();
            request.serviceOptionValues().forEach(v -> all.add(v.serviceOptionId()));
            return all;
        }
    }

    /**
     * The newest post-deployment check of the target version with the same content and the same values of the options
     * this change sets, whichever instance it ran on (e.g. a test instance updated before). Secret values are not
     * compared. The order is named, not the instance: the requester may have no access to it.
     */
    @Override
    public List<Evidence> evidence(ChangeRequest cr) {
        if ((cr.action() != ChangeRequestAction.UPDATE && cr.action() != ChangeRequestAction.DEPLOY)
                || cr.toVersionId() == null || cr.serviceOfferingId() == null) {
            return List.of();
        }
        var optionValues = new java.util.HashMap<String, String>();
        for (var value : cr.serviceOptionValues() == null ? List.<ServiceOptionValueInput>of() : cr.serviceOptionValues()) {
            if (!ChangeRequestMapper.MASK.equals(value.value())) {
                optionValues.put(value.serviceOptionId(), String.valueOf(value.value()));
            }
        }
        ServiceOfferingVersion version;
        try {
            version = this.serviceOfferingVersionHandler.getServiceOfferingVersionById(cr.serviceOfferingId(), cr.toVersionId());
        } catch (Exception e) {
            return List.of();
        }
        return this.serviceInstancesHandler.getLatestVerifiedOrder(version, optionValues)
                .map(order -> new Evidence(EVIDENCE_POST_DEPLOYMENT_CHECK,
                        order.getVerificationState() == VerificationState.PASSED ? EvidenceStatus.PASSED : EvidenceStatus.FAILED,
                        "service-order:" + order.getId(), "Post-deployment check of version " + version.getVersion() + " "
                        + order.getVerificationState() + " after the update of " + order.getCreated().toInstant()
                        + " (same content and same values of the changed options)", RecordedBy.SLM))
                .stream().toList();
    }

    @Override
    public java.util.Map<String, String> currentOptionValues(ResolvedTarget target) {
        return target.targetServiceInstanceId() == null ? java.util.Map.of()
                : this.installedOptionValues(target.targetServiceInstanceId());
    }

    private java.util.Map<String, String> installedOptionValues(UUID serviceInstanceId) {
        var values = new java.util.HashMap<String, String>();
        this.serviceInstancesHandler.getInstalledOptionValues(serviceInstanceId)
                .forEach((id, value) -> values.put(id, value == null ? null : String.valueOf(value)));
        return values;
    }

    /** The option values of a request as values of an order; a missing id or value is rejected. */
    private static List<ServiceOptionValue> optionValues(List<ServiceOptionValueInput> inputs) {
        var values = new ArrayList<ServiceOptionValue>();
        for (var input : inputs == null ? List.<ServiceOptionValueInput>of() : inputs) {
            require(input.serviceOptionId() != null && input.value() != null,
                    "Service option values need serviceOptionId and value");
            values.add(new ServiceOptionValue(input.serviceOptionId(), input.value()));
        }
        return values;
    }

    @Override
    public ExecutionResult execute(ChangeRequest cr, Authentication executor) {
        var jwt = jwt(executor);
        try {
            return switch (cr.action()) {
                case DEPLOY -> this.deploy(cr, jwt);
                case UPDATE -> {
                    this.requireUnchangedSinceApproval(cr, jwt);
                    this.requireOptionsUnchangedSinceApproval(cr);
                    this.serviceInstancesHandler.updateServiceInstanceToVersion(cr.targetServiceInstanceId(),
                            cr.toVersionId(), optionValues(cr.serviceOptionValues()), cr.title(), cr.executedOnBehalfOf(), cr.id(), jwt);
                    yield this.started(ServiceJobRun.CORRELATION_TYPE_UPDATE, cr.targetServiceInstanceId());
                }
                case ROLLBACK -> {
                    // runs as rollback order: the service management checks that the version ran on the instance
                    this.requireUnchangedSinceApproval(cr, jwt);
                    this.serviceInstancesHandler.rollbackServiceInstance(cr.targetServiceInstanceId(),
                            cr.toVersionId(), cr.title(), cr.executedOnBehalfOf(), cr.id(), jwt);
                    yield this.started(ServiceJobRun.CORRELATION_TYPE_UPDATE, cr.targetServiceInstanceId());
                }
                case UNDEPLOY -> {
                    // removes only the instance as it was when the change request was decided
                    this.requireUnchangedSinceApproval(cr, jwt);
                    this.serviceInstancesHandler.deleteServiceInstanceOfUser(cr.targetServiceInstanceId(),
                            cr.executedOnBehalfOf(), cr.id(), jwt);
                    yield this.started(ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, cr.targetServiceInstanceId());
                }
                default -> throw new IllegalArgumentException("Unsupported action " + cr.action());
            };
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, describe(e), e);
        }
    }

    /**
     * Where the execution stands: a job of the change request runs (known to the job registry) or waits for a
     * production window; else what the ansible_service says about the last recorded job. Empty if the ansible_service
     * cannot be asked right now.
     */
    @Override
    public Optional<ExecutionStatus> executionStatus(ChangeRequest cr, Authentication executor) {
        var running = this.serviceJobRegistry.findByChangeRequestId(cr.id());
        if (running.isPresent()) {
            var jobId = running.get().getAnsibleJobId();
            return Optional.of(ExecutionStatus.running(jobId == null ? null : jobId.toString()));
        }
        if (this.gatedJobs != null && this.gatedJobs.findByChangeRequestId(cr.id()).stream()
                .anyMatch(job -> job.getState() == GatedJobState.WAITING || job.getState() == GatedJobState.STARTING)) {
            return Optional.of(ExecutionStatus.running(null));
        }
        var jobIds = cr.jobIds() == null ? List.<String>of() : cr.jobIds();
        if (jobIds.isEmpty()) {
            return Optional.of(ExecutionStatus.lost("No job of the change request is running and none was recorded "
                    + "(e.g. the service management restarted while the job started)"));
        }
        var jobId = jobIds.get(jobIds.size() - 1);
        UUID ansibleJobId;
        try {
            ansibleJobId = UUID.fromString(jobId);
        } catch (IllegalArgumentException e) {
            return Optional.of(ExecutionStatus.lost("Job " + jobId + " is not an ansible job"));
        }
        try {
            var status = this.serviceJobRegistry.jobStatus(jwt(executor).getToken().getTokenValue(), ansibleJobId);
            if (status.isEmpty()) {
                return Optional.of(ExecutionStatus.lost("Job " + jobId + " is not known to the ansible service"));
            }
            if (!status.get().isFinal()) {
                return Optional.of(ExecutionStatus.running(jobId));
            }
            var succeeded = status.get() == org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus.SUCCESSFUL;
            return Optional.of(new ExecutionStatus(succeeded ? ExecutionStatus.Progress.SUCCEEDED
                    : ExecutionStatus.Progress.FAILED, jobId, "Job " + jobId + " ended " + status.get()
                    + "; its result was not received by the service management (e.g. restart), the service instance"
                    + " may not show it"));
        } catch (AnsibleJobRejectedException e) {
            LOG.debug("Status of job [id='{}'] of change request [id='{}'] not available ({})", jobId, cr.id(),
                    e.getErrorCode());
            return Optional.empty();
        }
    }

    /** The instance must still run the version the change request was approved for. */
    private void requireUnchangedSinceApproval(ChangeRequest cr, JwtAuthenticationToken jwt) throws Exception {
        if (cr.fromVersionId() == null) {
            return;
        }
        var instance = this.serviceInstancesHandler.getServiceInstanceOfUser(cr.targetServiceInstanceId(), jwt);
        if (!cr.fromVersionId().equals(instance.getServiceOfferingVersionId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service instance [" + cr.targetServiceInstanceId()
                    + "] no longer runs version [" + cr.fromVersionId() + "] the change request was approved for");
        }
    }

    /**
     * The options the change request changes must still have the old values it was approved with: otherwise the step
     * from the old to the new value is another one than the one that was decided on. Secret values are masked on the
     * change request and cannot be compared.
     */
    private void requireOptionsUnchangedSinceApproval(ChangeRequest cr) {
        var optionChanges = (cr.changes() == null ? List.<Change>of() : cr.changes()).stream()
                .filter(c -> c.recordedBy() == RecordedBy.SLM && c.key().startsWith(Change.KEY_OPTION_PREFIX)
                        && !ChangeRequestMapper.MASK.equals(c.newValue()))
                .toList();
        if (optionChanges.isEmpty()) {
            return;
        }
        var installed = this.installedOptionValues(cr.targetServiceInstanceId());
        for (var change : optionChanges) {
            var optionId = change.key().substring(Change.KEY_OPTION_PREFIX.length());
            if (!Objects.equals(change.oldValue(), installed.get(optionId))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Service option '" + optionId
                        + "' of service instance [" + cr.targetServiceInstanceId()
                        + "] no longer has the value the change request was approved for");
            }
        }
    }

    private ExecutionResult deploy(ChangeRequest cr, JwtAuthenticationToken jwt) throws Exception {
        var serviceOrder = new ServiceOrder();
        serviceOrder.setDeploymentCapabilityServiceId(cr.deploymentCapabilityServiceId());
        var values = new ArrayList<ServiceOptionValue>();
        for (var value : cr.serviceOptionValues()) {
            values.add(new ServiceOptionValue(value.serviceOptionId(), value.value()));
        }
        serviceOrder.setServiceOptionValues(values);
        serviceOrder.setOnBehalfOf(cr.executedOnBehalfOf());
        serviceOrder.setChangeRequestId(cr.id());
        var access = this.accessOfDeployment(cr, jwt);
        serviceOrder.setOwners(access.owners());
        serviceOrder.setOperators(access.operators());
        this.serviceOfferingOrderHandler.orderServiceOfferingById(cr.serviceOfferingId(), cr.toVersionId(),
                serviceOrder, jwt);
        return this.started(ServiceJobRun.CORRELATION_TYPE_DEPLOY, serviceOrder.getServiceInstanceId());
    }

    /** Who gets access to the instance of a deploy change request: owners (OWNER) and operators (OPERATE). */
    record DeploymentAccess(List<String> owners, List<String> operators) {
    }

    /**
     * Who the instance of a deploy change request belongs to (not the approver): a person who asked for it owns it. An
     * agent's instance belongs to the owner groups the target resource has at execution time (read fresh from the
     * Resource Management; fails closed if they cannot be read), and the agent may operate it (read it, propose
     * follow-up changes; it cannot start jobs itself, the guard holds them) but not change who has access or delete
     * it. Without owner groups: the person whose rights were checked (the approver); if a rule approved the change,
     * nobody (only administrators).
     */
    DeploymentAccess accessOfDeployment(ChangeRequest cr, JwtAuthenticationToken jwt) {
        var requester = cr.requester();
        if (requester != null && requester.type() == RequesterType.HUMAN && requester.subject() != null) {
            return new DeploymentAccess(List.of(USER_PREFIX + requester.subject()), List.of());
        }
        // same resources as the snapshot taken when the change request was created: target first, then affected
        var resourceIds = new java.util.LinkedHashSet<UUID>();
        if (cr.targetResourceId() != null) {
            resourceIds.add(cr.targetResourceId());
        }
        if (cr.affectedResourceIds() != null) {
            resourceIds.addAll(cr.affectedResourceIds());
        }
        var caller = Caller.of(jwt);
        var owners = new java.util.LinkedHashSet<String>();
        for (var resourceId : resourceIds) {
            owners.addAll(new java.util.TreeSet<>(this.resourceAccess.currentOwnerGroups(caller, resourceId)));
        }
        // the person whose rights were checked (the approver); never the agent itself when a rule approved its
        // change: an agent does not become owner of what it deployed (then only administrators have full access)
        if (owners.isEmpty() && cr.executedOnBehalfOf() != null
                && (requester == null || !cr.executedOnBehalfOf().equals(requester.subject()))) {
            owners.add(USER_PREFIX + cr.executedOnBehalfOf());
        }
        var operators = new ArrayList<String>();
        if (requester != null && requester.subject() != null
                && !owners.contains(USER_PREFIX + requester.subject())) {
            operators.add(USER_PREFIX + requester.subject());
        }
        return new DeploymentAccess(new ArrayList<>(owners), operators);
    }

    private static final String USER_PREFIX = "/users/";

    private ExecutionResult started(String correlationType, UUID serviceInstanceId) {
        var jobId = this.serviceJobRegistry.find(ServiceJobRun.key(correlationType, serviceInstanceId.toString()))
                .map(ServiceJobRun::getAnsibleJobId)
                .map(UUID::toString)
                .orElse(null);
        return new ExecutionResult(serviceInstanceId, jobId);
    }

    private static JwtAuthenticationToken jwt(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return jwt;
        }
        throw new AccessDeniedException("Service operations need a token");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    static String sha256(String content) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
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
