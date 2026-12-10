package org.eclipse.slm.resource_management.common.aas.submodels;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShellDescriptor;
import org.eclipse.slm.aas.core.id.IdEncoder;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/aas")
@Tag(name = "Submodel Templates")
public class SubmodelTemplatesRestController {

    private final static Logger LOG = LoggerFactory.getLogger(SubmodelTemplatesRestController.class);

    private final AasRegistryClient aasRegistryClient;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelTemplatesProperties submodelTemplatesProperties;

    public SubmodelTemplatesRestController(AasRegistryClientFactory aasRegistryClientFactory,
                                           AasRepositoryClientFactory aasRepositoryClientFactory,
                                           SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                           SubmodelTemplatesProperties submodelTemplatesProperties) {
        this.submodelTemplatesProperties = submodelTemplatesProperties;
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
    }

    @RequestMapping(value = "/submodels/templates", method = RequestMethod.GET)
    @Operation(summary = "Get the known submodel templates (configured via slm.aas.submodel-templates)")
    public ResponseEntity<List<SubmodelTemplateDTO>> getSubmodelTemplates() {
        var submodelTemplates = this.submodelTemplatesProperties.getSubmodelTemplates().stream()
                .map(entry -> new SubmodelTemplateDTO(entry.getName(), entry.getSemanticId()))
                .collect(Collectors.toList());

        return ResponseEntity.ok(submodelTemplates);
    }

    @RequestMapping(value = "/submodels/templates/{smTemplateSemanticId}/instances", method = RequestMethod.GET)
    @Operation(summary = "Get instances of submodel templates using semantic id")
    public ResponseEntity getSubmodelTemplateInstancesBySemanticId(
            @Parameter(in = ParameterIn.PATH, description = "The semantic id to search for submodel instances (UTF8-BASE64-URL-encoded)", required = true, schema = @Schema(implementation = String.class))
            @PathVariable(name = "smTemplateSemanticId") String smTemplateSemanticIdBase64Encoded,
            @RequestParam(name = "filterByAasId", required = false) String filterByAasId
    ) {
        var semanticId = IdEncoder.decode(smTemplateSemanticIdBase64Encoded);
        List<Map<String, String>> submodelTemplateInstances = new ArrayList<>();

        var shellDescriptors = this.aasRegistryClient.streamAllShellDescriptors().toList();
        var submodelIdToAasDescriptor = new HashMap<String, AssetAdministrationShellDescriptor>();
        for (var aasDescriptor : shellDescriptors) {
            // Not every registered shell is in the AAS repository: e.g. the ResourceTypes shell is served by the
            // resource management itself. Such a shell has no instances to offer; failing here made the whole
            // request fail (404), so AAS_SM_TEMPLATE options could never be selected when ordering.
            var aasOptional = aasRepositoryClient.findShell(aasDescriptor.getId());
            if (aasOptional.isEmpty()) {
                LOG.debug("AAS with ID {} is registered but not in the AAS repository, skipped", aasDescriptor.getId());
                continue;
            }
            var aas = aasOptional.get();

            for (var submodelRef : aas.getSubmodels()) {
                var submodelId = submodelRef.getKeys().get(0).getValue();
                submodelIdToAasDescriptor.put(submodelId, aasDescriptor);
            }
        }

        var allSubmodelDescriptors = this.submodelRegistryClient.streamAllSubmodelDescriptors().toList();
        for(var submodelDescriptor : allSubmodelDescriptors) {
            if (submodelDescriptor.getSemanticId() != null) {
                for (var semanticIdKey : submodelDescriptor.getSemanticId().getKeys()) {
                    if (semanticIdKey.getValue().equals(semanticId)) {
                        var aasDescriptor = submodelIdToAasDescriptor.get(submodelDescriptor.getId());
                        if (aasDescriptor != null) {
                            var submodelTemplateInstance = new HashMap<String, String>();
                            submodelTemplateInstance.put("id", aasDescriptor.getId());
                            submodelTemplateInstance.put("name", aasDescriptor.getIdShort());
                            submodelTemplateInstance.put("aasEndpoint", aasDescriptor.getEndpoints().get(0).getProtocolInformation().getHref());
                            submodelTemplateInstance.put("smEndpoint", submodelDescriptor.getEndpoints().get(0).getProtocolInformation().getHref());
                            submodelTemplateInstances.add(submodelTemplateInstance);
                        }
                    }
                }
            }
        }

        if (filterByAasId != null) {
            submodelTemplateInstances = submodelTemplateInstances.stream()
                    .filter(smti -> smti.get("id").equals(filterByAasId))
                    .collect(Collectors.toList());
        }

        return ResponseEntity.ok(submodelTemplateInstances);
    }
}
