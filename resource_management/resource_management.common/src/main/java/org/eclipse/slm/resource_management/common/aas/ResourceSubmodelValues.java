package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.core.id.IdEncoder;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.handler.AasEndpointHandler;
import org.eclipse.slm.aas.server.core.http.AasRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Collects the ValueOnly representation of all submodels of a resource shell, the local ones and those of other
 * servers (see the endpoint's {@code RemoteSubmodelProvider}). The AAS API has no collective ValueOnly of a shell,
 * so the Resource Management reads the shell's references and every referenced submodel through its own endpoint
 * (in process, with the caller's token) and returns them as a map from the submodel's idShort.
 * <p>
 * A caller that needs only some submodels names their idShorts. Submodels of other servers can be large, so a
 * submodel whose descriptor in the Submodel Registry has another idShort is not read at all; the others (no
 * descriptor, no idShort in it, or the registry not reachable) are filtered by the idShort of their metadata.
 */
@Component
public class ResourceSubmodelValues {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceSubmodelValues.class);

    private final AasEndpointHandler handler;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Autowired
    public ResourceSubmodelValues(@Qualifier("resourcesEndpoint") AasEndpoint resourcesEndpoint,
                                  SubmodelRegistryClientFactory submodelRegistryClientFactory) {
        this(resourcesEndpoint, AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory));
    }

    /**
     * @param submodelRegistryClient used to skip submodels by the idShort of their descriptor; {@code null}: submodels
     *                               are filtered by the idShort of their metadata only
     */
    public ResourceSubmodelValues(AasEndpoint resourcesEndpoint, SubmodelRegistryClient submodelRegistryClient) {
        this.handler = AasEndpointHandler.of(resourcesEndpoint);
        this.submodelRegistryClient = submodelRegistryClient;
    }

    /** The values of all submodels of the resource, see {@link #collect(UUID, String, Set)}. */
    public Map<String, Map<String, Object>> collect(UUID resourceId, String bearerToken) {
        return collect(resourceId, bearerToken, Set.of());
    }

    /**
     * @param bearerToken the token of the caller, forwarded to remote submodel servers; may be {@code null}
     * @param idShorts    the idShorts of the submodels wanted; empty: all submodels
     * @return idShort of the submodel to {@code id}, {@code idShort}, {@code semanticId} (if any) and
     *         {@code valuesOnlyMap}; a submodel that cannot be read is left out, unless it was refused because of
     *         overload (HTTP 503, see {@code slm.aas.remote.max-concurrent-reads}): then the result would be
     *         incomplete without a hint
     * @throws ShellNotFoundException if the resource has no AAS
     * @throws SubmodelsOverloadedException if a submodel was refused because of overload
     */
    public Map<String, Map<String, Object>> collect(UUID resourceId, String bearerToken, Set<String> idShorts) {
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
        var overloaded = new java.util.LinkedHashSet<String>();
        for (var reference : references.node().path("result")) {
            var submodelId = reference.path("keys").path(0).path("value").asString(null);
            if (submodelId == null) {
                continue;
            }
            if (!idShorts.isEmpty() && excludedByDescriptor(submodelId, idShorts)) {
                continue;
            }
            var submodelPath = shellPath + "/submodels/" + IdEncoder.encode(submodelId);
            var metadata = get(submodelPath + "/$metadata", bearerToken);
            if (metadata.node() == null) {
                if (metadata.status() == 503) {
                    overloaded.add(submodelId);
                }
                LOG.debug("Metadata of submodel '{}' not available: HTTP {}", submodelId, metadata.status());
                continue;
            }
            var idShort = metadata.node().path("idShort").asString(submodelId);
            if (!idShorts.isEmpty() && !idShorts.contains(idShort)) {
                continue;
            }
            var value = get(submodelPath + "/$value", bearerToken);
            if (value.node() == null) {
                if (value.status() == 503) {
                    overloaded.add(submodelId);
                }
                LOG.debug("Value only representation of submodel '{}' not available: HTTP {}", submodelId,
                        value.status());
                continue;
            }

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
        if (!overloaded.isEmpty()) {
            throw new SubmodelsOverloadedException(shellId, overloaded);
        }
        return values;
    }

    /**
     * Whether the descriptor of the submodel in the Submodel Registry names an idShort that is not wanted. No
     * registry, no descriptor, no idShort in it (or the submodel id as idShort) or a failing registry: not excluded, the metadata decides.
     */
    private boolean excludedByDescriptor(String submodelId, Set<String> idShorts) {
        if (submodelRegistryClient == null) {
            return false;
        }
        try {
            return submodelRegistryClient.findSubmodelDescriptor(submodelId)
                    .map(descriptor -> descriptor.getIdShort() != null
                            // some registrations carry the submodel id as idShort: no real idShort, the metadata decides
                            && !descriptor.getIdShort().equals(submodelId)
                            && !idShorts.contains(descriptor.getIdShort()))
                    .orElse(false);
        } catch (RuntimeException e) {
            LOG.debug("Descriptor of submodel '{}' not readable, filtering by its metadata: {}", submodelId,
                    e.getMessage());
            return false;
        }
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
