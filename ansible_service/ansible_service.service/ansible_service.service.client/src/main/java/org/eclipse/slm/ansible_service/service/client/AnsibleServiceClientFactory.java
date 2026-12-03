package org.eclipse.slm.ansible_service.service.client;

import feign.Request;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Creates clients for the ansible_service. Jobs are created with the user's (or system's) token as bearer and the
 * caller's own service-account token in the X-Slm-Service-Authorization header (see AnsibleJobsRestApi#createJob).
 * The service token is added by the client itself (see {@link #create(String, Supplier)}).
 */
@Component
public class AnsibleServiceClientFactory {

    static final String SERVICE_NAME = "ansible-service";
    /** server.servlet.context-path of the ansible_service (deployment.path), also registered as contextPath metadata. */
    static final String DEFAULT_CONTEXT_PATH = "/ansible-service";

    private final LoadBalancerClient loadBalancerClient;
    private final ObjectProvider<FeignHttpMessageConverters> messageConverters;

    private final Request.Options jobsOptions;

    @Autowired
    public AnsibleServiceClientFactory(LoadBalancerClient loadBalancerClient,
                                       ObjectProvider<FeignHttpMessageConverters> messageConverters) {
        this(loadBalancerClient, messageConverters, AnsibleServiceClient.JOBS_OPTIONS);
    }

    /** @param jobsOptions timeouts of the jobs client (tests) */
    AnsibleServiceClientFactory(LoadBalancerClient loadBalancerClient,
                                ObjectProvider<FeignHttpMessageConverters> messageConverters, Request.Options jobsOptions) {
        this.loadBalancerClient = loadBalancerClient;
        this.messageConverters = messageConverters;
        this.jobsOptions = jobsOptions;
    }

    /**
     * Client authenticated with {@code bearerToken} that additionally sends the calling service's own
     * service-account token (raw or {@code "Bearer <token>"}) from {@code serviceTokenSupplier} in the
     * X-Slm-Service-Authorization header, unless a request sets the header explicitly. Pass {@code null} as
     * {@code serviceAuthorization} argument of {@code createJob}.
     */
    public AnsibleServiceClient create(String bearerToken, Supplier<String> serviceTokenSupplier) {
        return create(new ServiceAuthorizationRequestInterceptor(bearerToken, serviceTokenSupplier));
    }

    private AnsibleServiceClient create(AuthRequestInterceptor interceptor) {
        return new AnsibleServiceClient(baseUrl(), this.messageConverters, interceptor, this.jobsOptions);
    }

    /** Base URL (including context path) of an ansible_service instance chosen by the load balancer. */
    String baseUrl() {
        var instance = this.loadBalancerClient.choose(SERVICE_NAME);
        if (instance == null) {
            throw new IllegalStateException("No service instance '" + SERVICE_NAME + "' found");
        }
        var metadata = instance.getMetadata();
        var contextPath = metadata == null ? DEFAULT_CONTEXT_PATH : metadata.getOrDefault("contextPath", DEFAULT_CONTEXT_PATH);
        return instance.getUri().toString() + contextPath;
    }
}
