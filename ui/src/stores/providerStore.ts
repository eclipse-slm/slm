import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import ApiState from "@/api/apiState";
import type {ServiceHoster} from "@/api/resource-management/client";

interface ProviderStoreState{
  apiState: number,
  // Not loaded by any action, consumers only show or count it
  virtualResourceProviders: unknown[],
  serviceHosters: ServiceHoster[]
}

export const useProviderStore = defineStore('providerStore', {
  persist: true,

  state:():ProviderStoreState => ({
    apiState: ApiState.INIT,
    virtualResourceProviders: [],
    serviceHosters: []
  }),

  getters: {
  },

  actions: {
    async getServiceHosters () {
      return await ResourceManagementClient.capabilityProvidersApi.getServiceHosters({})
          .then(response => {
            if(response.data){
              this.serviceHosters = response.data;
            }
          }).catch(logRequestError)
    },
    async updateStore () {
      if (this.apiState === ApiState.INIT) {
        this.apiState = ApiState.LOADING;
      } else {
        this.apiState = ApiState.UPDATING;
      }

      return Promise.all([
        this.getServiceHosters()
      ]).then(() => {
        this.apiState = ApiState.LOADED;
        console.log("providerStore updated")
      }).catch((e) => {
        this.apiState = ApiState.ERROR;
        console.log("Failed to update providerStore: ", e)
      });
    },
  },

});
