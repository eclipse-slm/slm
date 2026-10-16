package org.eclipse.slm.ansible_service.service.client;

import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig;
import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;

public class AnsibleServiceClient extends AbstractApiClient {

    private final AnsibleJobsApiClient jobs;

    public AnsibleServiceClient(String baseUrl, ObjectFactory<HttpMessageConverters> messageConverters,
                                AuthRequestInterceptor authRequestInterceptor) {
        super(baseUrl, messageConverters, authRequestInterceptor);
        this.jobs = buildFeignClient(AnsibleJobsApiClient.class, this.baseUrl + AnsibleJobsRestApiConfig.BASE_PATH);
    }

    public AnsibleJobsApiClient jobs() {
        return jobs;
    }

    /** Base URL of the ansible_service instance (including its context path). */
    public String getBaseUrl() {
        return this.baseUrl;
    }
}
