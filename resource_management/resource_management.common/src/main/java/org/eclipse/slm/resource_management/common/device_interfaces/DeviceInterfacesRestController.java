package org.eclipse.slm.resource_management.common.device_interfaces;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.UserContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.UUID;

/** Interfaces of a resource (where its services are reached, which values they offer); they appear in its AID. */
@RestController
@RequestMapping("/resources/{resourceId}/interfaces")
@Tag(name = "Resource interfaces")
public class DeviceInterfacesRestController {

    private final DeviceInterfaceService service;

    public DeviceInterfacesRestController(DeviceInterfaceService service) {
        this.service = service;
    }

    private static UserContext user() {
        return UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
    }

    private static <T> T parse(java.util.function.Supplier<T> parser) {
        try {
            return parser.get();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Spring does not serialize the reason of a ResponseStatusException; clients and the UI read {@code message}. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<java.util.Map<String, String>> reason(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(java.util.Map.of("message", e.getReason() != null ? e.getReason() : e.getStatusCode().toString()));
    }

    @GetMapping
    @Operation(operationId = "getInterfacesOfResource", summary = "Get the interfaces entered at the resource")
    public List<DeviceInterface> get(@PathVariable(name = "resourceId") UUID resourceId) {
        return service.list(resourceId, user());
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "replaceInterfacesOfResource", summary = "Replace all interfaces entered at the resource",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json", array = @ArraySchema(schema = @Schema(implementation = DeviceInterface.class)))))
    public List<DeviceInterface> replaceAll(@PathVariable(name = "resourceId") UUID resourceId, @RequestBody String body) {
        return service.replaceAll(resourceId, parse(() -> DeviceInterfaceMapping.parseList(body)), user());
    }

    @PutMapping(value = "/{name}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "putInterfaceOfResource", summary = "Create or replace one interface of the resource",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = DeviceInterface.class))))
    public DeviceInterface put(@PathVariable(name = "resourceId") UUID resourceId, @PathVariable(name = "name") String name,
                               @RequestBody String body) {
        var itf = parse(() -> DeviceInterfaceMapping.parse(body));
        if (itf.name() != null && !itf.name().equals(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The name in the body differs from the one in the path");
        }
        var named = new DeviceInterface(name, itf.title(), itf.protocol(), itf.host(), itf.port(), itf.path(),
                itf.contentType(), itf.purposes(), itf.security(), itf.dataPoints());
        return service.put(resourceId, named, user());
    }

    @DeleteMapping("/{name}")
    @Operation(operationId = "deleteInterfaceOfResource", summary = "Delete one interface of the resource")
    public ResponseEntity<Void> delete(@PathVariable(name = "resourceId") UUID resourceId, @PathVariable(name = "name") String name) {
        service.delete(resourceId, name, user());
        return ResponseEntity.noContent().build();
    }
}
