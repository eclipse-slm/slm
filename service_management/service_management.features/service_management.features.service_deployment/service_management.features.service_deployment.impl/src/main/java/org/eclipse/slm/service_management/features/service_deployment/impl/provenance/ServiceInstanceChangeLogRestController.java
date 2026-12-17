package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.StoredChangeLogEntry;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads the change log of a service instance. There is deliberately no write, update or delete endpoint. */
@RestController
@RequestMapping("/services/instances/{serviceInstanceId}/change-log")
public class ServiceInstanceChangeLogRestController {

    private final ChangeLogService changeLogService;
    private final InstanceProvenanceService provenance;

    public ServiceInstanceChangeLogRestController(ChangeLogService changeLogService,
                                                  InstanceProvenanceService provenance) {
        this.changeLogService = changeLogService;
        this.provenance = provenance;
    }

    @GetMapping
    public List<StoredChangeLogEntry> getEntries(@PathVariable("serviceInstanceId") UUID serviceInstanceId, JwtAuthenticationToken jwt){
        this.checkAccess(serviceInstanceId, jwt);
        return this.changeLogService.getEntries(serviceInstanceId);
    }

    @GetMapping("/verify")
    public ResponseEntity<Map<String, Boolean>> verify(@PathVariable("serviceInstanceId") UUID serviceInstanceId, JwtAuthenticationToken jwt){
        this.checkAccess(serviceInstanceId, jwt);
        return ResponseEntity.ok(Map.of("valid", this.changeLogService.verify(serviceInstanceId)));
    }

    /** Works after the undeployment too: access comes from the owner group snapshot, not from the live instance. */
    private void checkAccess(UUID serviceInstanceId, JwtAuthenticationToken jwt) {
        if (!this.provenance.canRead(serviceInstanceId, jwt)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Service instance not found");
        }
    }
}
