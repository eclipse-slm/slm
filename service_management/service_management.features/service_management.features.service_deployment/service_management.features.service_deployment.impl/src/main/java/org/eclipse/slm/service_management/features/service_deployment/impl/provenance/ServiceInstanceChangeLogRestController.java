package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.StoredChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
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
    private final ServiceInstancesHandler serviceInstancesHandler;

    public ServiceInstanceChangeLogRestController(ChangeLogService changeLogService,
                                                  ServiceInstancesHandler serviceInstancesHandler) {
        this.changeLogService = changeLogService;
        this.serviceInstancesHandler = serviceInstancesHandler;
    }

    @GetMapping
    public List<StoredChangeLogEntry> getEntries(@PathVariable UUID serviceInstanceId, JwtAuthenticationToken jwt)
            throws ServiceInstanceNotFoundException {
        this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwt);
        return this.changeLogService.getEntries(serviceInstanceId);
    }

    @GetMapping("/verify")
    public ResponseEntity<Map<String, Boolean>> verify(@PathVariable UUID serviceInstanceId, JwtAuthenticationToken jwt)
            throws ServiceInstanceNotFoundException {
        this.serviceInstancesHandler.getServiceInstanceOfUser(serviceInstanceId, jwt);
        return ResponseEntity.ok(Map.of("valid", this.changeLogService.verify(serviceInstanceId)));
    }
}
