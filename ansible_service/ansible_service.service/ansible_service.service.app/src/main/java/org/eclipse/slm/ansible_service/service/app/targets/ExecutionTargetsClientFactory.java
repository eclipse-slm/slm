package org.eclipse.slm.ansible_service.service.app.targets;

import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.BearerTokenAuthRequestInterceptor;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.stereotype.Component;

/** Creates clients for the execution-targets endpoint of resource management, authenticated with the job's token. */
@Component
public class ExecutionTargetsClientFactory {

    static final String RESOURCE_MANAGEMENT_SERVICE = "resource-management";
    /** server.servlet.context-path of resource management (deployment.path); it registers no contextPath metadata. */
    static final String DEFAULT_CONTEXT_PATH = "/resource-management";
    static final String RESOURCES_PATH = "/resources";

    private final LoadBalancerClient loadBalancerClient;
    private final ObjectFactory<HttpMessageConverters> messageConverters;

    public ExecutionTargetsClientFactory(LoadBalancerClient loadBalancerClient,
                                         ObjectFactory<HttpMessageConverters> messageConverters) {
        this.loadBalancerClient = loadBalancerClient;
        this.messageConverters = messageConverters;
    }

    public ExecutionTargetsApi create(String bearerToken) {
        return new Client(baseUrl(), this.messageConverters, bearerToken).api;
    }

    /** Base URL of the resources API of a resource management instance chosen by the load balancer. */
    String baseUrl() {
        var instance = this.loadBalancerClient.choose(RESOURCE_MANAGEMENT_SERVICE);
        if (instance == null) {
            throw new IllegalStateException("No service instance '" + RESOURCE_MANAGEMENT_SERVICE + "' found");
        }
        var metadata = instance.getMetadata();
        var contextPath = metadata == null ? DEFAULT_CONTEXT_PATH : metadata.getOrDefault("contextPath", DEFAULT_CONTEXT_PATH);
        return instance.getUri().toString() + contextPath + RESOURCES_PATH;
    }

    private static class Client extends AbstractApiClient {
        final ExecutionTargetsApi api;

        Client(String baseUrl, ObjectFactory<HttpMessageConverters> converters, String bearerToken) {
            super(baseUrl, converters, new BearerTokenAuthRequestInterceptor(bearerToken));
            this.api = buildFeignClient(ExecutionTargetsApi.class, baseUrl);
        }
    }
}
