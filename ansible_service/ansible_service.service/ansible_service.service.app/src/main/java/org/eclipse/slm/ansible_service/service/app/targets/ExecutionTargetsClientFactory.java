package org.eclipse.slm.ansible_service.service.app.targets;

import feign.Request;
import feign.Retryer;
import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.BearerTokenAuthRequestInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Creates clients for the execution-targets endpoint of resource management, authenticated with the job's token. */
@Component
public class ExecutionTargetsClientFactory {

    static final String RESOURCE_MANAGEMENT_SERVICE = "resource-management";
    /** server.servlet.context-path of resource management (deployment.path); it registers no contextPath metadata. */
    static final String DEFAULT_CONTEXT_PATH = "/resource-management";
    static final String RESOURCES_PATH = "/resources";

    /**
     * Timeouts of the lookup: connect 3 s, read 15 s. Together with {@link Retryer#NEVER_RETRY} a hanging resource
     * management cannot hold a job creation (and a slot of {@code ansibleResolveExecutor}) much longer than the
     * read timeout; the overall deadline is {@code ansible-service.jobs.resolve-timeout-seconds}.
     */
    static final Request.Options OPTIONS = new Request.Options(3, TimeUnit.SECONDS, 15, TimeUnit.SECONDS, true);

    private final LoadBalancerClient loadBalancerClient;
    private final ObjectProvider<FeignHttpMessageConverters> messageConverters;
    private final Request.Options options;

    @Autowired
    public ExecutionTargetsClientFactory(LoadBalancerClient loadBalancerClient,
                                         ObjectProvider<FeignHttpMessageConverters> messageConverters) {
        this(loadBalancerClient, messageConverters, OPTIONS);
    }

    /** @param options timeouts of the clients (tests) */
    ExecutionTargetsClientFactory(LoadBalancerClient loadBalancerClient,
                                  ObjectProvider<FeignHttpMessageConverters> messageConverters, Request.Options options) {
        this.loadBalancerClient = loadBalancerClient;
        this.messageConverters = messageConverters;
        this.options = options;
    }

    /** Client with bounded timeouts that never retries (a failed lookup fails the job creation). */
    public ExecutionTargetsApi create(String bearerToken) {
        return new Client(baseUrl(), this.messageConverters, bearerToken, this.options).api;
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

        Client(String baseUrl, ObjectProvider<FeignHttpMessageConverters> converters, String bearerToken,
               Request.Options options) {
            super(baseUrl, converters, new BearerTokenAuthRequestInterceptor(bearerToken));
            this.api = buildFeignClient(ExecutionTargetsApi.class, baseUrl, options, Retryer.NEVER_RETRY);
        }
    }
}
