package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.StoredChangeLogEntry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads the change log of a service instance. There is deliberately no write, update or delete endpoint. */
@Tag(name = "Service Instance Change Log")
@RestController
@RequestMapping("/services/instances/{serviceInstanceId}/change-log")
public class ServiceInstanceChangeLogRestController {

    private final ChangeLogService changeLogService;
    private final InstanceProvenanceService provenance;
    private final KnownInstanceCheck knownInstances;

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 1000;

    public ServiceInstanceChangeLogRestController(ChangeLogService changeLogService,
                                                  InstanceProvenanceService provenance,
                                                  KnownInstanceCheck knownInstances) {
        this.changeLogService = changeLogService;
        this.provenance = provenance;
        this.knownInstances = knownInstances;
    }

    /**
     * One page of the log. {@code order=asc} (default) returns the entries with a sequence greater than {@code cursor},
     * oldest first; {@code order=desc} the newest entries, optionally only those with a sequence smaller than
     * {@code cursor}. The header {@code X-Next-Cursor} carries the cursor of the next page (absent on the last page),
     * {@code X-Total-Count} the number of stored entries.
     */
    @Operation(operationId = "getChangeLogEntries", summary = "Get a page of the change log of a service instance")
    @GetMapping
    public ResponseEntity<List<StoredChangeLogEntry>> getEntries(@PathVariable("serviceInstanceId") UUID serviceInstanceId,
                                                                 @RequestParam(value = "limit", defaultValue = "" + DEFAULT_LIMIT) int limit,
                                                                 @RequestParam(value = "cursor", required = false) Long cursor,
                                                                 @RequestParam(value = "order", defaultValue = "asc") String order,
                                                                 JwtAuthenticationToken jwt){
        this.checkAccess(serviceInstanceId, jwt);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + MAX_LIMIT);
        }
        boolean desc;
        if ("desc".equalsIgnoreCase(order)) desc = true;
        else if ("asc".equalsIgnoreCase(order)) desc = false;
        else throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "order must be asc or desc");
        // one more than asked tells whether another page follows
        var fetched = desc
                ? this.changeLogService.getLatest(serviceInstanceId, cursor, limit + 1)
                : this.changeLogService.getPage(serviceInstanceId, cursor == null ? 0 : cursor, limit + 1);
        var page = fetched.size() > limit ? fetched.subList(0, limit) : fetched;
        var response = ResponseEntity.ok().header("X-Total-Count", String.valueOf(this.changeLogService.count(serviceInstanceId)));
        if (fetched.size() > limit) {
            response.header("X-Next-Cursor", String.valueOf(page.get(page.size() - 1).getSequence()));
        }
        return response.body(page);
    }

    @Operation(operationId = "verifyChangeLog", summary = "Verify the hash chain of the change log")
    @GetMapping("/verify")
    public ResponseEntity<Map<String, Boolean>> verify(@PathVariable("serviceInstanceId") UUID serviceInstanceId, JwtAuthenticationToken jwt){
        this.checkAccess(serviceInstanceId, jwt);
        return ResponseEntity.ok(Map.of("valid", this.changeLogService.verify(serviceInstanceId)));
    }

    /** Works after the undeployment too: access comes from the owner group snapshot, not from the live instance. */
    private void checkAccess(UUID serviceInstanceId, JwtAuthenticationToken jwt) {
        // an unknown instance is 404 for admins too (they would otherwise get an empty, "valid" log)
        if (!this.knownInstances.exists(serviceInstanceId) || !this.provenance.canRead(serviceInstanceId, jwt)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Service instance not found");
        }
    }
}
