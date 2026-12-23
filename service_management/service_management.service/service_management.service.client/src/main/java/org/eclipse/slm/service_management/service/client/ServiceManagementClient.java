package org.eclipse.slm.service_management.service.client;

import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategoriesRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategoriesRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRepositoriesRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRepositoriesRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendorsRestApi;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendorsRestApiConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;

public class ServiceManagementClient extends AbstractApiClient {

    private final ServiceOfferingCategoriesRestApi serviceOfferingCategoriesRestApi;
    private final ServiceOfferingRestApi serviceOfferingRestApi;
    private final ServiceOfferingVersionsRestApi serviceOfferingVersionsRestApi;
    private final ServiceVendorsRestApi serviceVendorsRestApi;
    private final ServiceRepositoriesRestApi serviceRepositoriesRestApi;

    public ServiceManagementClient(String serviceManagementBaseUrl,
                                   ObjectProvider<FeignHttpMessageConverters> messageConverters,
                                   AuthRequestInterceptor authRequestInterceptor) {
        super(serviceManagementBaseUrl, messageConverters, authRequestInterceptor);

        var serviceCategoriesRestApiBaseUrl = this.baseUrl + ServiceOfferingCategoriesRestApiConfig.BASE_PATH;
        this.serviceOfferingCategoriesRestApi = this.buildFeignClient(ServiceOfferingCategoriesRestApi.class, serviceCategoriesRestApiBaseUrl);
        var serviceOfferingRestApiBaseUrl = this.baseUrl + ServiceOfferingRestApiConfig.BASE_PATH;
        this.serviceOfferingRestApi = this.buildFeignClient(ServiceOfferingRestApi.class, serviceOfferingRestApiBaseUrl);
        var serviceOfferingVersionsRestApiBaseUrl = this.baseUrl + ServiceOfferingVersionsRestApiConfig.BASE_PATH;
        this.serviceOfferingVersionsRestApi = this.buildFeignClient(ServiceOfferingVersionsRestApi.class, serviceOfferingVersionsRestApiBaseUrl);
        var serviceVendorsRestApiBaseUrl = this.baseUrl + ServiceVendorsRestApiConfig.BASE_PATH;
        this.serviceVendorsRestApi = this.buildFeignClient(ServiceVendorsRestApi.class, serviceVendorsRestApiBaseUrl);
        var serviceRepositoriesRestApiBaseUrl = this.baseUrl + ServiceRepositoriesRestApiConfig.BASE_PATH;
        this.serviceRepositoriesRestApi = this.buildFeignClient(ServiceRepositoriesRestApi.class, serviceRepositoriesRestApiBaseUrl);
    }

    public ServiceOfferingCategoriesRestApi serviceCategories() {
        return this.serviceOfferingCategoriesRestApi;
    }

    public ServiceOfferingRestApi serviceOfferings() {
        return this.serviceOfferingRestApi;
    }

    public ServiceOfferingVersionsRestApi serviceOfferingVersions() {
        return this.serviceOfferingVersionsRestApi;
    }

    public ServiceRepositoriesRestApi serviceRepositories() {
        return this.serviceRepositoriesRestApi;
    }

    public ServiceVendorsRestApi serviceVendors() {
        return this.serviceVendorsRestApi;
    }
}

