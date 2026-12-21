import {
    GatedServiceJobsApi,
    ProductionWindowsApi,
    AutonomyPoliciesApi,
    ChangeRequestsApi,
    ServiceCategoriesApi,
    ServiceInstanceChangeLogApi,
    ServiceInstanceGroupsApi,
    ServiceInstancesApi,
    ServiceManagementVariablesApi,
    ServiceOfferingsApi,
    ServiceOfferingVersionsApi,
    ServiceRepositoriesApi,
    ServiceRolloutsApi,
    ServiceVendorsApi,
    UsersApi
} from "@/api/service-management/client";


class ServiceManagementClient {

    api = "/service-management";

    serviceInstancesGroupsApi = new ServiceInstanceGroupsApi(undefined, this.api);
    serviceInstancesApi = new ServiceInstancesApi(undefined, this.api);
    serviceInstanceChangeLogApi = new ServiceInstanceChangeLogApi(undefined, this.api);
    variablesApi = new ServiceManagementVariablesApi(undefined, this.api);
    serviceOfferingsApi = new ServiceOfferingsApi(undefined, this.api);
    serviceOfferingVersionsApi = new ServiceOfferingVersionsApi(undefined, this.api);
    serviceVendorsApi = new ServiceVendorsApi(undefined, this.api);
    usersApi = new UsersApi(undefined, this.api);
    serviceCategoriesApi = new ServiceCategoriesApi(undefined, this.api);
    serviceRepositoriesApi = new ServiceRepositoriesApi(undefined, this.api);
    serviceRolloutsApi = new ServiceRolloutsApi(undefined, this.api);
    gatedServiceJobsApi = new GatedServiceJobsApi(undefined, this.api);
    productionWindowsApi = new ProductionWindowsApi(undefined, this.api);
    autonomyPoliciesApi = new AutonomyPoliciesApi(undefined, this.api);
    // Change requests and change management (risk classes, settings, change control per resource)
    changeRequestsApi = new ChangeRequestsApi(undefined, this.api);

}


export default new ServiceManagementClient();