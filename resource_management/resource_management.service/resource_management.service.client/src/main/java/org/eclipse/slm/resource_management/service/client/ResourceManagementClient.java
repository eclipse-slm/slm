package org.eclipse.slm.resource_management.service.client;

import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.eclipse.slm.resource_management.common.resources.ResourcesRestApiConfig;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesRestApiConfig;
import org.eclipse.slm.resource_management.features.capabilities.providers.ProvidersRestApiConfig;
import org.eclipse.slm.resource_management.features.profiler.ProfilerRestApiConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;

public class ResourceManagementClient extends AbstractApiClient {

    private final ProfilerRestApiClient profilerRestApiClient;
    private final CapabilitiesApiClient capabilitiesApiClient;
    private final ProvidersApiClient providersApiClient;
    private final ResourcesApiClient resourcesApiClient;
    private final TargetRuntimeApiClient targetRuntimeApiClient;
    private final ProductionWindowStateApiClient productionWindowStateApiClient;
    private final ResourceChangePlanApiClient resourceChangePlanApiClient;

    public ResourceManagementClient(String resourceManagementBaseUrl,
                                    ObjectProvider<FeignHttpMessageConverters> messageConverters,
                                    AuthRequestInterceptor authRequestInterceptor) {
        super(resourceManagementBaseUrl, messageConverters, authRequestInterceptor);

        var profilerRestApiBaseUrl = this.baseUrl + ProfilerRestApiConfig.BASE_PATH;
        this.profilerRestApiClient = this.buildFeignClient(ProfilerRestApiClient.class, profilerRestApiBaseUrl);
        var capabilitiesRestApiBaseUrl = this.baseUrl + CapabilitiesRestApiConfig.BASE_PATH;
        this.capabilitiesApiClient = this.buildFeignClient(CapabilitiesApiClient.class, capabilitiesRestApiBaseUrl);
        var providersRestApiBaseUrl = this.baseUrl + ProvidersRestApiConfig.BASE_PATH;
        this.providersApiClient = this.buildFeignClient(ProvidersApiClient.class, providersRestApiBaseUrl);
        var resourcesRestApiBaseUrl = this.baseUrl + ResourcesRestApiConfig.BASE_PATH;
        this.resourcesApiClient = this.buildFeignClient(ResourcesApiClient.class, resourcesRestApiBaseUrl);
        this.targetRuntimeApiClient = this.buildFeignClient(TargetRuntimeApiClient.class, resourcesRestApiBaseUrl);
        this.productionWindowStateApiClient = this.buildFeignClient(ProductionWindowStateApiClient.class, resourcesRestApiBaseUrl);
        this.resourceChangePlanApiClient = this.buildFeignClient(ResourceChangePlanApiClient.class, resourcesRestApiBaseUrl);
    }

    public ProfilerRestApiClient profiler() {
        return profilerRestApiClient;
    }
    public CapabilitiesApiClient capabilities() {
        return this.capabilitiesApiClient;
    }
    public ProvidersApiClient providers() {
        return providersApiClient;
    }

    public ResourcesApiClient resources() {
        return resourcesApiClient;
    }

    public ProductionWindowStateApiClient productionWindows() {
        return productionWindowStateApiClient;
    }

    public ResourceChangePlanApiClient changePlans() {
        return resourceChangePlanApiClient;
    }

    public TargetRuntimeApiClient targetRuntimes() {
        return targetRuntimeApiClient;
    }
}
