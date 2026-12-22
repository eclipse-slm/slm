package org.eclipse.slm.service_management.features.change_requests.impl;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestsRestApiConfig;
import org.eclipse.slm.service_management.features.change_requests.api.DecisionRequest;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Change requests. Agents (role {@code slm-agent}, which also have {@code slm-user}) may create, submit, withdraw and
 * read them; deciding, executing and reviewing is for persons (checked in {@link ChangeRequestService}).
 */
@RestController
@RequestMapping(ChangeRequestsRestApiConfig.BASE_PATH)
@Tag(name = ChangeRequestsRestApiConfig.TAG)
@AuthorizedAsSlmUser
public class ChangeRequestsRestController {

    private final ChangeRequestService changeRequestService;

    public ChangeRequestsRestController(ChangeRequestService changeRequestService) {
        this.changeRequestService = changeRequestService;
    }

    @GetMapping
    @Operation(summary = "Get the change requests visible to the caller, newest first")
    public ResponseEntity<List<ChangeRequest>> getChangeRequests(
            @RequestParam(name = "state", required = false) Set<ChangeRequestState> states,
            @RequestParam(name = "targetId", required = false) UUID targetId,
            @RequestParam(name = "awaitingMyDecision", defaultValue = "false") boolean awaitingMyDecision,
            @RequestParam(name = "includeArchived", defaultValue = "false") boolean includeArchived,
            @Parameter(description = "Page (from 0); without page and size all are returned")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "Page size, at most " + ChangeRequestService.MAX_PAGE_SIZE)
            @RequestParam(name = "size", required = false) Integer size) {
        if (page == null && size == null) {
            var all = this.changeRequestService.list(Caller.current(), states, targetId, awaitingMyDecision,
                    includeArchived, 0, Integer.MAX_VALUE);
            return ResponseEntity.ok().header(TOTAL_COUNT_HEADER, String.valueOf(all.total())).body(all.items());
        }
        var pageSize = size == null ? 50 : Math.min(size, ChangeRequestService.MAX_PAGE_SIZE);
        var result = this.changeRequestService.list(Caller.current(), states, targetId, awaitingMyDecision,
                includeArchived, page == null ? 0 : page, pageSize);
        return ResponseEntity.ok().header(TOTAL_COUNT_HEADER, String.valueOf(result.total())).body(result.items());
    }

    /** Number of visible change requests matching the filter (all pages). */
    static final String TOTAL_COUNT_HEADER = "X-Total-Count";

    @PostMapping
    @Operation(summary = "Create a change request (submitted right away unless submit=false)")
    public ResponseEntity<ChangeRequest> createChangeRequest(@RequestBody ChangeRequestCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(this.changeRequestService.create(request, Caller.current()));
    }

    @GetMapping("/{changeRequestId}")
    @Operation(summary = "Get a change request")
    public ResponseEntity<ChangeRequest> getChangeRequest(@PathVariable("changeRequestId") UUID changeRequestId) {
        return ResponseEntity.ok(this.changeRequestService.get(changeRequestId, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/submit")
    @Operation(summary = "Submit a draft change request for approval")
    public ResponseEntity<ChangeRequest> submit(@PathVariable("changeRequestId") UUID changeRequestId) {
        return ResponseEntity.ok(this.changeRequestService.submit(changeRequestId, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/approve")
    @Operation(summary = "Approve a submitted change request (persons only, never the requester)")
    public ResponseEntity<ChangeRequest> approve(@PathVariable("changeRequestId") UUID changeRequestId,
                                                 @RequestBody(required = false) DecisionRequest decision) {
        return ResponseEntity.ok(this.changeRequestService.approve(changeRequestId, decision, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/reject")
    @Operation(summary = "Reject a submitted change request (persons only, never the requester)")
    public ResponseEntity<ChangeRequest> reject(@PathVariable("changeRequestId") UUID changeRequestId,
                                                @RequestBody(required = false) DecisionRequest decision) {
        return ResponseEntity.ok(this.changeRequestService.reject(changeRequestId, decision, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/withdraw")
    @Operation(summary = "Withdraw a change request that is not executed yet (requester or administrator)")
    public ResponseEntity<ChangeRequest> withdraw(@PathVariable("changeRequestId") UUID changeRequestId) {
        return ResponseEntity.ok(this.changeRequestService.withdraw(changeRequestId, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/execute")
    @Operation(summary = "Execute an approved change request (role slm-operator, not agents)")
    public ResponseEntity<ChangeRequest> execute(@PathVariable("changeRequestId") UUID changeRequestId) {
        return ResponseEntity.ok(this.changeRequestService.execute(changeRequestId, Caller.current()));
    }

    @PostMapping("/{changeRequestId}/review")
    @Operation(summary = "Confirm an automatically approved change after the fact")
    public ResponseEntity<ChangeRequest> confirmReview(@PathVariable("changeRequestId") UUID changeRequestId,
                                                       @RequestBody(required = false) DecisionRequest decision) {
        return ResponseEntity.ok(this.changeRequestService.confirmReview(changeRequestId,
                decision == null ? null : decision.comment(), Caller.current()));
    }

    @PostMapping("/emergency")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Emergency change: execute at once without approval (administrators, recorded and notified)")
    public ResponseEntity<ChangeRequest> emergency(@RequestBody ChangeRequestCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(this.changeRequestService.executeEmergency(request, Caller.current()));
    }

    @PostMapping("/archive")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Archive change requests (hidden from the default list, never deleted)")
    public ResponseEntity<Map<String, Integer>> archive(@RequestBody List<UUID> changeRequestIds) {
        return ResponseEntity.ok(Map.of("archived",
                this.changeRequestService.archive(changeRequestIds, Caller.current())));
    }

    /** Body of {@code POST /archive/by-filter}. */
    public record ArchiveByFilterRequest(java.time.Instant before, Set<ChangeRequestState> states, UUID targetId) {
    }

    @PostMapping("/archive/by-filter")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Archive the final change requests that ended before a point in time",
            description = "Optionally only in the given final states and/or for one resource or service instance. "
                    + "Never deletes; every change request gets the same change-log entry as with /archive. "
                    + "With dryRun=true only the number of matches is returned.")
    public ResponseEntity<Map<String, Integer>> archiveByFilter(
            @RequestBody ArchiveByFilterRequest filter,
            @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun) {
        var result = this.changeRequestService.archiveByFilter(
                new ChangeRequestService.ArchiveFilter(filter.before(), filter.states(), filter.targetId()),
                dryRun, Caller.current());
        return ResponseEntity.ok(Map.of("matched", result.matched(), "archived", result.archived()));
    }

    /** Two decisions at the same time: the second one sees a changed request and is told so. */
    @org.springframework.web.bind.annotation.ExceptionHandler(
            org.springframework.orm.ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<String> onConcurrentChange(RuntimeException e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                .body("The change request was changed at the same time, reload and try again");
    }
}
