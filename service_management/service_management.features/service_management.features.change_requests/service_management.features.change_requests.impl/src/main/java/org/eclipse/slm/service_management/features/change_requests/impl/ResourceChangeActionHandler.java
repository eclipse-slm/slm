package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.PlannedChangeActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.change_requests.impl.ResourceChangePlans.PlanRef;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Changes of resources themselves, which the resource management plans and carries out
 * ({@link ChangeRequestAction#RESOURCE_JOB}, {@link ChangeRequestAction#FIRMWARE_UPDATE}). Only the user who planned
 * the change may propose it, or the resource management for them (e.g. for an update rule they created).
 */
@Component
class ResourceChangeActionHandler implements PlannedChangeActionHandler {

    private final ResourceChangePlans plans;
    private final KeycloakAdminClient keycloakAdminClient;
    /** Keycloak client of the resource management, as an installation creates it. */
    static final String DEFAULT_RESOURCE_MANAGEMENT_CLIENT_ID = "resource_management";

    private final String resourceManagementClientId;

    ResourceChangeActionHandler(ResourceChangePlans plans, KeycloakAdminClient keycloakAdminClient,
            @Value("${service-management.change-requests.resource-management-client-id:"
                    + DEFAULT_RESOURCE_MANAGEMENT_CLIENT_ID + "}")
            String resourceManagementClientId) {
        this.plans = plans;
        this.keycloakAdminClient = keycloakAdminClient;
        this.resourceManagementClientId = resourceManagementClientId;
    }

    static boolean isPlanOfResources(ChangeRequestAction action) {
        return action == ChangeRequestAction.RESOURCE_JOB || action == ChangeRequestAction.FIRMWARE_UPDATE;
    }

    @Override
    public boolean supports(ChangeRequestAction action) {
        return isPlanOfResources(action);
    }

    @Override
    public ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester) {
        var ref = PlanRef.parse(request.targetRef()).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "targetRef has to name the planned change (<type>:<id>)"));
        var plan = this.plans.plan(ref).orElseThrow(() -> notFound(request.targetRef()));
        var caller = Caller.of(requester);
        if (this.isResourceManagement(caller)) {
            this.requireRights(plan);
        } else if (!Objects.equals(caller.subject(), plan.requesterId())) {
            // not found instead of forbidden: do not reveal the plans of others
            throw notFound(request.targetRef());
        }
        if (actionOf(plan.kind()) != request.action()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The planned change needs the action "
                    + actionOf(plan.kind()));
        }
        this.closedReason(ref).ifPresent(reason -> {
            throw new ResponseStatusException(HttpStatus.CONFLICT, reason);
        });
        var resourceIds = plan.items().stream().map(ResourceChangePlan.Item::resourceId).distinct().toList();
        return new ResolvedTarget(resourceIds.size() == 1 ? resourceIds.get(0) : null, null, request.targetRef(),
                resourceIds, List.of(), null, null, null, null);
    }

    /** The user the resource management proposes for has to be allowed to do the change themselves. */
    private void requireRights(ResourceChangePlan plan) {
        var access = plan.requesterId() == null ? Optional.<KeycloakUserAccess>empty()
                : this.keycloakAdminClient.getUserAccess(plan.requesterId());
        if (access.isEmpty()) {
            throw new AccessDeniedException("The user the change is planned for was deleted or disabled");
        }
        if (SlmOperatorAccess.decide(access.get().realmRoles()) != SlmOperatorAccess.Decision.ALLOWED) {
            throw new AccessDeniedException("The user the change is planned for may not start jobs");
        }
        var resourceIds = plan.items().stream().map(ResourceChangePlan.Item::resourceId).collect(Collectors.toSet());
        if (!this.plans.executableBy(plan.requesterId(), resourceIds).containsAll(resourceIds)) {
            throw new AccessDeniedException("The user the change is planned for has no access to all of its resources");
        }
    }

    @Override
    public Optional<Requester> proposedFor(ChangeRequestCreateRequest request, Authentication requester) {
        if (!this.isResourceManagement(Caller.of(requester))) {
            return Optional.empty();
        }
        var plan = PlanRef.parse(request.targetRef()).flatMap(this.plans::plan)
                .orElseThrow(() -> notFound(request.targetRef()));
        return Optional.of(new Requester(plan.requesterId(), this.resourceManagementClientId, RequesterType.SYSTEM));
    }

    private boolean isResourceManagement(Caller caller) {
        return caller.isSystem() && this.resourceManagementClientId.equals(
                caller.jwt().getToken().getClaimAsString("azp"));
    }

    @Override
    public List<Change> plannedChanges(ChangeRequestCreateRequest request) {
        var plan = PlanRef.parse(request.targetRef()).flatMap(this.plans::plan)
                .orElseThrow(() -> notFound(request.targetRef()));
        return plan.items().stream().map(item -> new Change(
                Change.KEY_RESOURCE_PREFIX + item.resourceId() + "." + plan.kind(), item.fromVersion(),
                item.toVersion() == null ? item.subject() : item.subject() + " " + item.toVersion(),
                RecordedBy.SLM)).toList();
    }

    /**
     * The versions of a firmware update per device, as stated by the resource management. Empty for other jobs, and if
     * the plan is not the one the change request was submitted for.
     */
    @Override
    public Optional<PerTargetChanges> perTargetChanges(ChangeRequest changeRequest) {
        if (changeRequest.action() != ChangeRequestAction.FIRMWARE_UPDATE) {
            return Optional.empty();
        }
        return this.plans.plan(refOf(changeRequest))
                .filter(plan -> plan.contentHash() != null && plan.contentHash().equals(changeRequest.contentHash()))
                .map(plan -> new PerTargetChanges(ChangeRequestAction.FIRMWARE_UPDATE, plan.items().stream()
                        .map(item -> TargetChange.ofFirmware(item.resourceId(), item.fromVersion(), item.toVersion()))
                        .toList()));
    }

    /** The hash of the plan itself: the resource management compares it before every start of a job. */
    @Override
    public String contentHash(ChangeRequest changeRequest) {
        return this.plans.plan(refOf(changeRequest)).map(ResourceChangePlan::contentHash).orElse(null);
    }

    @Override
    public ExecutionResult execute(ChangeRequest changeRequest, Authentication executor) {
        if (!this.plans.start(refOf(changeRequest), changeRequest.id())) {
            throw notFound(changeRequest.targetRef());
        }
        return new ExecutionResult(null, null, true);
    }

    @Override
    public Optional<ExecutionStatus> executionStatus(ChangeRequest changeRequest, Authentication executor) {
        var status = this.plans.status(refOf(changeRequest));
        if (status.isEmpty()) {
            return Optional.of(ExecutionStatus.lost("the resource management does not know the change any more"));
        }
        var detail = status.get().detail();
        return Optional.of(switch (status.get().progress()) {
            case RUNNING -> ExecutionStatus.running(null);
            case SUCCEEDED -> new ExecutionStatus(ExecutionStatus.Progress.SUCCEEDED, null, detail);
            case FAILED -> new ExecutionStatus(ExecutionStatus.Progress.FAILED, null, detail);
            case CANCELED -> new ExecutionStatus(ExecutionStatus.Progress.FAILED, null,
                    detail == null ? "Canceled" : "Canceled: " + detail);
        });
    }

    @Override
    public Optional<Instant> plannedStart(ChangeRequest changeRequest) {
        return this.plans.plan(refOf(changeRequest)).map(ResourceChangePlan::scheduledAt);
    }

    @Override
    public Optional<String> closedReason(ChangeRequest changeRequest) {
        return this.closedReason(refOf(changeRequest));
    }

    private Optional<String> closedReason(PlanRef ref) {
        var status = this.plans.status(ref);
        if (status.isEmpty()) {
            return Optional.of("The planned change does not exist any more");
        }
        if (status.get().progress() == ResourceChangePlanStatus.Progress.RUNNING) {
            return Optional.empty();
        }
        var detail = status.get().detail();
        return Optional.of("The planned change is " + status.get().progress() + (detail == null ? "" : ": " + detail));
    }

    @Override
    public void ended(ChangeRequest changeRequest, String reason) {
        this.plans.end(refOf(changeRequest), changeRequest.id(), switch (changeRequest.state()) {
            case REJECTED -> ResourceChangePlanOutcome.REJECTED;
            case WITHDRAWN -> ResourceChangePlanOutcome.WITHDRAWN;
            default -> ResourceChangePlanOutcome.FAILED;
        }, reason);
    }

    static ChangeRequestAction actionOf(ResourceJobKind kind) {
        return kind == ResourceJobKind.FIRMWARE_UPDATE ? ChangeRequestAction.FIRMWARE_UPDATE
                : ChangeRequestAction.RESOURCE_JOB;
    }

    private static PlanRef refOf(ChangeRequest changeRequest) {
        return PlanRef.parse(changeRequest.targetRef()).orElseThrow(() -> new IllegalStateException(
                "Change request [" + changeRequest.id() + "] names no planned change"));
    }

    private static ResponseStatusException notFound(String targetRef) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Planned change [" + targetRef + "] not found");
    }
}
