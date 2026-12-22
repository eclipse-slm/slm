package org.eclipse.slm.service_management.features.change_requests.impl;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestsRestApiConfig;
import org.eclipse.slm.service_management.features.change_requests.api.ResourceChangeControl;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/** Configuration of the change management: risk classes, global settings, resources under change control. */
@RestController
@RequestMapping(ChangeRequestsRestApiConfig.CHANGE_MANAGEMENT_BASE_PATH)
@Tag(name = ChangeRequestsRestApiConfig.TAG)
@AuthorizedAsSlmUser
public class ChangeManagementRestController {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ChangeManagementRestController.class);


    /** What the caller may do, for the UI. */
    public record MyPermissions(boolean agent, boolean operator, boolean admin, List<Integer> approvableRiskClasses) {
    }

    /** Body of {@code PUT /resources/{id}}. */
    public record ResourceChangeControlRequest(boolean enabled) {
    }

    private final RiskClassService riskClassService;

    private final ChangeControlService changeControlService;

    private final ChangeRequestService changeRequestService;

    public ChangeManagementRestController(RiskClassService riskClassService, ChangeControlService changeControlService,
                                          ChangeRequestService changeRequestService) {
        this.riskClassService = riskClassService;
        this.changeControlService = changeControlService;
        this.changeRequestService = changeRequestService;
    }

    @GetMapping("/my-permissions")
    @Operation(summary = "What the caller may do in the change management")
    public ResponseEntity<MyPermissions> getMyPermissions() {
        var caller = Caller.current();
        var approvable = this.riskClassService.getAll().stream()
                .filter(rc -> RiskClassApproverResolver.matches(rc, caller))
                .map(RiskClass::level)
                .toList();
        return ResponseEntity.ok(new MyPermissions(caller.isAgent(), caller.isOperator(), caller.isAdmin(), approvable));
    }

    @GetMapping("/risk-classes")
    @Operation(summary = "Get the risk classes with their approval rules",
            description = "Approver roles and groups and the flags agentsMayPropose and autoApprove are only filled for"
                    + " persons with slm-admin, slm-operator or slm-approver; others (e.g. agents) get level, name,"
                    + " description and the number of required approvals")
    public ResponseEntity<List<RiskClass>> getRiskClasses() {
        var all = this.riskClassService.getAll();
        if (Caller.current().mayReadChangeControlRules()) {
            return ResponseEntity.ok(all);
        }
        return ResponseEntity.ok(all.stream().map(ChangeManagementRestController::withoutRules).toList());
    }

    /** What everyone may see of a risk class: what it is called and how many approvals it needs. */
    static RiskClass withoutRules(RiskClass riskClass) {
        return new RiskClass(riskClass.level(), riskClass.name(), riskClass.description(),
                riskClass.requiredApprovals(), java.util.Set.of(), java.util.Set.of(), false, false);
    }

    @PutMapping("/risk-classes/{level}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Create or change a risk class")
    public ResponseEntity<RiskClass> putRiskClass(@PathVariable("level") int level, @RequestBody RiskClass riskClass) {
        if (riskClass.level() != level) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Level in path and body differ");
        }
        return ResponseEntity.ok(this.riskClassService.save(riskClass));
    }

    @DeleteMapping("/risk-classes/{level}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Delete a risk class")
    public ResponseEntity<Void> deleteRiskClass(@PathVariable("level") int level) {
        this.riskClassService.delete(level);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/settings")
    @Operation(summary = "Get the global settings of the change control",
            description = "Only for persons with slm-admin, slm-operator or slm-approver (403 otherwise)")
    public ResponseEntity<ChangeControlSettings> getSettings() {
        if (!Caller.current().mayReadChangeControlRules()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Reading the change control settings needs the role slm-admin, slm-operator or slm-approver");
        }
        return ResponseEntity.ok(this.changeControlService.getSettings());
    }

    @PutMapping("/settings")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Change the global settings of the change control")
    public ResponseEntity<ChangeControlSettings> putSettings(@RequestBody ChangeControlSettings settings) {
        this.riskClassService.get(settings.defaultRiskClass());
        LOG.warn("Change control settings changed by '{}': {}", Caller.current().name(), settings);
        return ResponseEntity.ok(this.changeControlService.saveSettings(settings));
    }

    @GetMapping("/resources")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get the resources with their own change control setting")
    public ResponseEntity<List<ResourceChangeControl>> getResourceSettings() {
        return ResponseEntity.ok(this.changeControlService.getResourceSettings());
    }

    @GetMapping("/resources/{resourceId}")
    @Operation(summary = "Whether the resource is under change control (its own setting or the global one)")
    public ResponseEntity<ResourceChangeControl> getResourceSetting(@PathVariable("resourceId") UUID resourceId) {
        return ResponseEntity.ok(new ResourceChangeControl(resourceId,
                this.changeControlService.isUnderChangeControl(resourceId)));
    }

    /** Body of {@code POST /resources/checks}. */
    public record ChangeControlCheckRequest(java.util.Set<UUID> resourceIds) {
    }

    /** Those of the asked resources that are under change control. */
    public record ChangeControlCheckResponse(java.util.Set<UUID> underChangeControl) {
    }

    private static final int MAX_CHECKED_RESOURCES = 10_000;

    @PostMapping("/resources/checks")
    @Operation(operationId = "checkChangeControlOfResources", summary = "Which of the resources are under change control")
    public ResponseEntity<ChangeControlCheckResponse> checkResources(@RequestBody ChangeControlCheckRequest request) {
        var ids = request.resourceIds();
        if (ids == null || ids.size() > MAX_CHECKED_RESOURCES || ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "resourceIds is missing or too long");
        }
        return ResponseEntity.ok(new ChangeControlCheckResponse(this.changeControlService.underChangeControl(ids)));
    }

    @GetMapping("/resource-changes/{changeRequestId}")
    @Operation(summary = "Whether jobs of a planned change of resources may start with the change request",
            description = "Only for the services of the SLM")
    public ResponseEntity<ResourceChangeApproval> getResourceChangeApproval(
            @PathVariable("changeRequestId") UUID changeRequestId) {
        if (!Caller.current().isSystem()) {
            throw new org.springframework.security.access.AccessDeniedException("Only for the services of the SLM");
        }
        return ResponseEntity.ok(this.changeRequestService.resourceChangeApproval(changeRequestId));
    }

    @PutMapping("/resources/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Put the resource under change control or exempt it (overrides the global setting)")
    public ResponseEntity<ResourceChangeControl> putResourceSetting(@PathVariable("resourceId") UUID resourceId,
                                                                    @RequestBody ResourceChangeControlRequest request) {
        LOG.warn("Change control of resource [id='{}'] set to {} by '{}'", resourceId,
                request.enabled() ? "enabled" : "exempt", Caller.current().name());
        return ResponseEntity.ok(this.changeControlService.saveResourceSetting(resourceId, request.enabled()));
    }

    @DeleteMapping("/resources/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Remove the setting of the resource (the global setting applies)")
    public ResponseEntity<Void> deleteResourceSetting(@PathVariable("resourceId") UUID resourceId) {
        LOG.warn("Own change control setting of resource [id='{}'] removed by '{}'", resourceId, Caller.current().name());
        this.changeControlService.deleteResourceSetting(resourceId);
        return ResponseEntity.noContent().build();
    }
}
