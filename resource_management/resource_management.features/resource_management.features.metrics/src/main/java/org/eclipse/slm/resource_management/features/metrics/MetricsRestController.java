package org.eclipse.slm.resource_management.features.metrics;

import io.swagger.v3.oas.annotations.tags.Tag;
import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.auth.JwtAuthenticationTokenAuthRequestInterceptor;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelEndpoints;
import tools.jackson.databind.json.JsonMapper;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping(MetricsRestApiConfig.BASE_PATH)
@Tag(name = MetricsRestApiConfig.TAG)
public class MetricsRestController implements MetricsRestApi {

    private final Logger LOG = LoggerFactory.getLogger(MetricsRestController.class);

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private final SubmodelRegistryClient submodelRegistryClient;

    public MetricsRestController(SubmodelRegistryClientFactory submodelRegistryClientFactory) {
        this.submodelRegistryClient = submodelRegistryClientFactory.clientBuilder().apiVersion(ApiVersion.V3_0).build();
    }

    @Override
    public ResponseEntity<Map<String, Object>> getMetric(
            UUID resourceId
    ) {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        Map<String, Object> monitoringValues = new HashMap<>();
        try {
            var submodelId = "PlatformResources-" + resourceId;
            var platformResourcesSubmodelDescriptorOptional = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);

            if (platformResourcesSubmodelDescriptorOptional.isPresent()) {
                var endpoints = platformResourcesSubmodelDescriptorOptional.get().getEndpoints();
                if (endpoints.size() > 0) {
                    var submodelEndpoint = endpoints.get(0);
                    var submodelServiceEndpointUrl = submodelEndpoint.getProtocolInformation().getHref();
                    var submodelServiceClient = SubmodelEndpoints.forUrl(submodelServiceEndpointUrl, ApiVersion.V3_0,
                            new JwtAuthenticationTokenAuthRequestInterceptor(jwtAuthenticationToken));
                    // ValueOnly of the submodel: JSON object with the values of all elements keyed by idShort
                    var submodelValues = JSON_MAPPER.readValue(submodelServiceClient.getSubmodelValue().toJson(), Map.class);

                    return ResponseEntity.ok(submodelValues);
                }
            }
        } catch (NullPointerException e) {
            LOG.info("Monitoring for resource with id '" + resourceId + "' not available (submodel not found)");
        } catch (RetryableException e) {
            // Transport error (e.g. connection refused)
            LOG.warn("Monitoring for resource with id '" + resourceId + "' not available (submodel not accessible)");
            return ResponseEntity.ok(monitoringValues);
        } catch (NotFoundException e) {
            // The monitoring service has no submodel for resources without Prometheus metrics
            LOG.info("Monitoring for resource with id '" + resourceId + "' not available (no metrics)");
        } catch (AasClientException e) {
            LOG.error(e.getMessage());
        }

        return ResponseEntity.ok(monitoringValues);
    }
}
