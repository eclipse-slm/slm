package org.eclipse.slm.platform_management.service.client;

import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.eclipse.slm.platform_management.features.credentials_management.api.CredentialManagementRestApiConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;

public class PlatformManagementClient extends AbstractApiClient {

    private final PlatformManagementCredentialsClient credentialsClient;

    public PlatformManagementClient(String platformManagementBaseUrl,
                                    ObjectProvider<FeignHttpMessageConverters> messageConverters,
                                    AuthRequestInterceptor authRequestInterceptor) {
        super(platformManagementBaseUrl, messageConverters, authRequestInterceptor);

        var credentialsApiBaseUrl = this.baseUrl + CredentialManagementRestApiConfig.BASE_PATH;
        this.credentialsClient = this.buildFeignClient(PlatformManagementCredentialsClient.class, credentialsApiBaseUrl);
    }

    public PlatformManagementClient (String platformManagementBaseUrl,
                                     ObjectProvider<FeignHttpMessageConverters> messageConverters,
                                     AuthRequestInterceptor authRequestInterceptor,
                                     PlatformManagementCredentialsClient platformManagementCredentialsClient) {
        super(platformManagementBaseUrl, messageConverters, authRequestInterceptor);
        
        this.credentialsClient = platformManagementCredentialsClient;
    }

    public PlatformManagementCredentialsClient credentials() {
        return credentialsClient;
    }
}
