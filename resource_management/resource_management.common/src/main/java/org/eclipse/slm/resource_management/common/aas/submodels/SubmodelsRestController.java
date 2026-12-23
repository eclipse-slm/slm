package org.eclipse.slm.resource_management.common.aas.submodels;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.codec.binary.Base64;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.SerializationException;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.aas.ResourceSubmodelValues;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.aas.SubmodelsOverloadedException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/resources")
@Tag(name = "Resources AAS")
public class SubmodelsRestController {

    private static final Logger LOG = LoggerFactory.getLogger(SubmodelsRestController.class);

    private final ResourcesManager resourcesManager;
    private final ResourcesSubmodelManager resourcesSubmodelManager;
    private final ResourceSubmodelValues resourceSubmodelValues;
    private final int retryAfterSeconds;

    @Autowired
    public SubmodelsRestController(
            ResourcesManager resourcesManager,
            ResourcesSubmodelManager resourcesSubmodelManager,
            ResourceSubmodelValues resourceSubmodelValues,
            @org.springframework.beans.factory.annotation.Value("${slm.aas.remote.overload-retry-after-seconds:2}")
            int retryAfterSeconds
    ) {
        this.retryAfterSeconds = retryAfterSeconds;
        this.resourcesManager = resourcesManager;
        this.resourcesSubmodelManager = resourcesSubmodelManager;
        this.resourceSubmodelValues = resourceSubmodelValues;
    }

    private UserContext currentUserContext() {
        var jwtAuthenticationToken =
                (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return UserContext.fromJwt(jwtAuthenticationToken);
    }

    /** Reading needs only read access; adding and deleting submodels needs the right to change the resource. */
    private BasicResource readableResource(UUID resourceId) {
        return this.resourcesManager.getResourceById(resourceId, currentUserContext(), AccessMode.READ)
                .orElseThrow(() -> new ResourceNotFoundException(resourceId));
    }

    @RequestMapping(value = "/{resourceId}/submodels", method = RequestMethod.GET)
    @Operation(summary = "Get resource submodels")
    public ResponseEntity getResourceSubmodels(
            @PathVariable(name = "resourceId") UUID resourceId
    ) throws ResourceNotFoundException {
        var resource = this.readableResource(resourceId);
        return ResponseEntity.ok(resourcesSubmodelManager.getSubmodels(resource));
    }

    @RequestMapping(value = "/{resourceId}/submodels/values", method = RequestMethod.GET)
    @Operation(summary = "Get the values of all submodels of a resource (local and remote), by submodel idShort",
            description = "With idShort, only the submodels with one of these idShorts; submodels of other servers "
                    + "whose descriptor names another idShort are not read. If a submodel was refused because too many "
                    + "remote reads run at once, the answer is 503 with Retry-After instead of an incomplete result.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "OK"),
                    @ApiResponse(responseCode = "503", description = "Overloaded, retry after the time in Retry-After")})
    public ResponseEntity getResourceSubmodelValues(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "idShort", required = false) List<String> idShorts
    ) throws ResourceNotFoundException {
        var resource = this.readableResource(resourceId);
        var jwtAuthenticationToken =
                (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        try {
            return ResponseEntity.ok(resourceSubmodelValues.collect(
                    resource.getId(), jwtAuthenticationToken.getToken().getTokenValue(),
                    idShorts == null ? Set.of() : Set.copyOf(idShorts)));
        } catch (SubmodelsOverloadedException e) {
            LOG.warn("{}", e.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
                    .body(Map.of("status", 503, "error", "Service Unavailable", "message", e.getMessage(),
                            "submodelIds", e.getSubmodelIds()));
        }
    }

    @RequestMapping(value = "/{resourceId}/submodels/aasx", method = RequestMethod.GET)
    @Operation(summary = "Export submodels of a resource as AASX",
            description = "Without idShort and submodelId all submodels except the platform submodels that Resource "
                    + "Management maintains itself; otherwise the submodels with one of the given idShorts or IDs. "
                    + "The file can be imported again with POST /resources/{id}/submodels. Concept descriptions the "
                    + "submodels refer to are included, supplementary files are not.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "AASX file"),
                    @ApiResponse(responseCode = "404", description = "No submodel matches")})
    public ResponseEntity<?> exportSubmodels(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "idShort", required = false) List<String> idShorts,
            @RequestParam(name = "submodelId", required = false) List<String> submodelIds
    ) throws ResourceNotFoundException, SerializationException, IOException {
        var resource = this.readableResource(resourceId);
        var aasx = this.resourcesSubmodelManager.exportSubmodelsAsAasx(resource,
                idShorts == null ? Set.of() : Set.copyOf(idShorts),
                submodelIds == null ? Set.of() : Set.copyOf(submodelIds));
        if (aasx == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"submodels-" + resourceId + ".aasx\"")
                .contentType(MediaType.parseMediaType("application/asset-administration-shell-package"))
                .body(aasx);
    }

    @RequestMapping(value = "/{resourceId}/submodels", consumes = {MediaType.MULTIPART_FORM_DATA_VALUE}, method = RequestMethod.POST)
    @Operation(summary = "Add submodels to existing resource")
    public ResponseEntity addSubmodels(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "aasx") MultipartFile aasxFile
    ) throws ResourceNotFoundException, IOException, InvalidFormatException, DeserializationException {
        var resource = this.resourcesManager.getResourceByIdOrThrow(resourceId, currentUserContext());
        var aasxFileInputStream = new BufferedInputStream(aasxFile.getInputStream());

        try {
            this.resourcesSubmodelManager.addSubmodelsFromAASX(ResourceAas.createAasIdFromResourceId(resource.getId()), aasxFileInputStream);
        } catch (InvalidFormatException | DeserializationException e) {
            LOG.warn("Invalid AASX file '{}' for resource '{}': {}", aasxFile.getOriginalFilename(), resourceId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid AASX file '" + aasxFile.getOriginalFilename() + "': " + e.getMessage(), e);
        }

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/{resourceId}/submodels/{submodelIdBase64Encoded}", method = RequestMethod.DELETE)
    @Operation(summary = "Delete resource submodel")
    public ResponseEntity deleteSubmodel(
            @PathVariable(name = "resourceId") UUID resourceId,
            @PathVariable(name = "submodelIdBase64Encoded") String submodelIdBase64Encoded
    ) throws ResourceNotFoundException {
        var resource = this.resourcesManager.getResourceByIdOrThrow(resourceId, currentUserContext());
        try {
            var submodelId = new String(Base64.decodeBase64(submodelIdBase64Encoded));
            resourcesSubmodelManager.deleteSubmodel(resource.getId(), submodelId);
        } catch (NullPointerException e) {
            return new ResponseEntity(HttpStatus.NOT_FOUND);
        }
        return new ResponseEntity(HttpStatus.OK);
    }
}
