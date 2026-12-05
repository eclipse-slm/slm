package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.aas.core.id.IdEncoder;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.handler.AasEndpointHandler;
import org.eclipse.slm.aas.server.core.http.AasRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Collects the ValueOnly representation of all submodels of a resource shell, the local ones and those of other
 * servers (see the endpoint's {@code RemoteSubmodelProvider}). The AAS API has no collective ValueOnly of a shell,
 * so the Resource Management reads the shell's references and every referenced submodel through its own endpoint
 * (in process, with the caller's token) and returns them as a map from the submodel's idShort.
 */
@Component
public class ResourceSubmodelValues {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceSubmodelValues.class);

    private final AasEndpointHandler handler;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public ResourceSubmodelValues(@Qualifier("resourcesEndpoint") AasEndpoint resourcesEndpoint) {
        this.handler = AasEndpointHandler.of(resourcesEndpoint);
    }

    /**
     * @param bearerToken the token of the caller, forwarded to remote submodel servers; may be {@code null}
     * @return idShort of the submodel to {@code id}, {@code idShort}, {@code semanticId} (if any) and
     *         {@code valuesOnlyMap}; a submodel that cannot be read is left out
     * @throws ShellNotFoundException if the resource has no AAS
     */
    public Map<String, Map<String, Object>> collect(UUID resourceId, String bearerToken) {
        var shellId = ResourceAas.createAasIdFromResourceId(resourceId);
        var shellPath = "/resources/shells/" + IdEncoder.encode(shellId);

        var references = get(shellPath + "/submodel-refs", bearerToken);
        if (references.status() == 404) {
            throw new ShellNotFoundException(shellId);
        }
        if (references.node() == null) {
            throw new IllegalStateException("Submodel references of shell '" + shellId + "' not readable: HTTP "
                    + references.status());
        }

        var values = new LinkedHashMap<String, Map<String, Object>>();
        for (var reference : references.node().path("result")) {
            var submodelId = reference.path("keys").path(0).path("value").asString(null);
            if (submodelId == null) {
                continue;
            }
            var submodelPath = shellPath + "/submodels/" + IdEncoder.encode(submodelId);
            var metadata = get(submodelPath + "/$metadata", bearerToken);
            var value = get(submodelPath + "/$value", bearerToken);
            if (metadata.node() == null || value.node() == null) {
                LOG.debug("Value only representation of submodel '{}' not available (metadata: HTTP {}, value: HTTP {})",
                        submodelId, metadata.status(), value.status());
                continue;
            }

            var idShort = metadata.node().path("idShort").asString(submodelId);
            var entry = new LinkedHashMap<String, Object>();
            entry.put("id", submodelId);
            entry.put("idShort", idShort);
            var semanticId = metadata.node().path("semanticId").path("keys").path(0).path("value").asString(null);
            if (semanticId != null) {
                entry.put("semanticId", semanticId);
            }
            entry.put("valuesOnlyMap", jsonMapper.convertValue(value.node(), Object.class));
            values.putIfAbsent(idShort, entry);
        }
        return values;
    }

    private Response get(String path, String bearerToken) {
        var request = AasRequest.builder().method("GET").rawPath(path);
        if (bearerToken != null) {
            request.bearerToken(bearerToken);
        }
        var response = handler.handle(request.build());
        if (response.status() < 200 || response.status() >= 300) {
            return new Response(response.status(), null);
        }
        try {
            return new Response(response.status(), jsonMapper.readTree(response.bodyBytes()));
        } catch (RuntimeException e) {
            LOG.debug("Response of '{}' is not JSON: {}", path, e.getMessage());
            return new Response(response.status(), null);
        }
    }

    private record Response(int status, JsonNode node) {
    }
}
