package org.eclipse.slm.resource_management.features.importer;

import org.eclipse.slm.resource_management.common.access.OwnerGroupCheck;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/importer")
@Tag(name = "Importer")
public class ImporterRestController {

    private final static Logger LOG = LoggerFactory.getLogger(ImporterRestController.class);

    private final ImporterService importerService;

    public ImporterRestController(ImporterService importerService) {
        this.importerService = importerService;
    }

    @RequestMapping(value = "/resources", consumes = {MediaType.MULTIPART_FORM_DATA_VALUE}, method = RequestMethod.POST)
    @Operation(summary = "Import resources from file")
    public ResponseEntity<Void> importFromFile(
            @RequestParam(name = "file") MultipartFile importFile,
            @RequestParam(name = "fullPathOwnerGroupId") String fullPathOwnerGroupId
    ) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        OwnerGroupCheck.checkOwnerGroup(jwtAuthenticationToken, fullPathOwnerGroupId);

        var importDefinition = this.importerService.getImportDefinition(importFile);
        this.importerService.importDevices(jwtAuthenticationToken, importDefinition, fullPathOwnerGroupId);
        this.importerService.importAasxFiles(jwtAuthenticationToken, importDefinition);

        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/capabilities", consumes = {MediaType.MULTIPART_FORM_DATA_VALUE}, method = RequestMethod.POST)
    @Operation(summary = "Import capabilities from file")
    public ResponseEntity<Void> importCapabilitiesFromFile(
            @RequestParam(name = "file") MultipartFile importFile,
            @RequestParam(name = "forceInstall", required = false, defaultValue = "false") boolean forceInstall,
            @RequestParam(name = "fullPathOwnerGroupId") String fullPathOwnerGroupId
    ) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        OwnerGroupCheck.checkOwnerGroup(jwtAuthenticationToken, fullPathOwnerGroupId);

        var importDefinition = this.importerService.getImportDefinition(importFile);
        this.importerService.importCapabilities(jwtAuthenticationToken, importDefinition, forceInstall, fullPathOwnerGroupId);

        return ResponseEntity.ok().build();
    }
}

