package org.eclipse.slm.ansible_service.service.client;

import feign.RequestTemplate;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig;
import org.eclipse.slm.common.restclient.feign.auth.BearerTokenAuthRequestInterceptor;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Sets the user's (or system's) token as {@code Authorization: Bearer ...} and the calling service's own
 * service-account token as {@code X-Slm-Service-Authorization: Bearer ...} (required by
 * {@link org.eclipse.slm.ansible_service.api.AnsibleJobsRestApi#createJob}).
 *
 * <p>The service token is obtained from the supplier per request (so a token cache/refresh of the caller is honoured)
 * and only if the request does not carry the header already, i.e. a value passed explicitly as {@code createJob}
 * argument wins and the header is never sent twice. A supplied value without "Bearer " prefix is prefixed.
 */
public class ServiceAuthorizationRequestInterceptor extends BearerTokenAuthRequestInterceptor {

    static final String BEARER_PREFIX = "Bearer ";

    private final Supplier<String> serviceTokenSupplier;

    public ServiceAuthorizationRequestInterceptor(String bearerToken, Supplier<String> serviceTokenSupplier) {
        super(bearerToken);
        this.serviceTokenSupplier = Objects.requireNonNull(serviceTokenSupplier, "serviceTokenSupplier");
    }

    @Override
    public void apply(RequestTemplate requestTemplate) {
        super.apply(requestTemplate);
        var header = AnsibleJobsRestApiConfig.SERVICE_AUTHORIZATION_HEADER;
        var existing = requestTemplate.headers().get(header);
        if (existing != null && !existing.isEmpty()) {
            return;
        }
        var token = this.serviceTokenSupplier.get();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("No service token available for header " + header);
        }
        token = token.trim();
        var value = token.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())
                ? token : BEARER_PREFIX + token;
        requestTemplate.header(header, value);
    }
}
