import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {DiscoveredResourceDTO, DiscoveryJobDTO, DriverInfo} from "@/api/resource-management/client";

/** Filters of the discovery inbox, kept in the store so that every reload of the inbox uses them */
export interface DiscoveryInboxFilter {
    removeDuplicates: boolean,
    onlyLatestJobs: boolean,
    includeIgnored: boolean,
}

interface DiscoveryStoreState{
    apiState: number,
    drivers: DriverInfo[],
    discoveredResources: DiscoveredResourceDTO[],
    discoveryJobs: DiscoveryJobDTO[],
    inboxFilter: DiscoveryInboxFilter,
}

export const useDiscoveryStore = defineStore('discoveryStore', {
    persist: true,

    state:():DiscoveryStoreState => ({
        apiState: ApiState.INIT,
        drivers: [],
        discoveredResources: [],
        discoveryJobs: [],
        inboxFilter: {
            removeDuplicates: false,
            onlyLatestJobs: false,
            includeIgnored: false,
        },
    }),

    getters: {
        discoveredResourceByResultId: (state) => (resultId) => {
            return state.discoveredResources.find(discoveredResource => discoveredResource.resultId === resultId)
        },

        discoveryJobById: (state) => (discoveryJobId): DiscoveryJobDTO | undefined => {
            return state.discoveryJobs.find(discoveryJob => discoveryJob.id === discoveryJobId)
        },
    },

    actions: {
        async updateDiscoveryStore () {
            console.log("Update discovery store")
            this.getDrivers().then();
            this.getDiscoveredResources().then();
            this.getDiscoveryJobs().then();
        },

        async getDrivers () {

            return await ResourceManagementClient.discoveryApi.getRegisteredDrivers().then(
                response => {
                    this.drivers = response.data;
                }
            ).catch(logRequestError)
        },

        async getDiscoveredResources () {
            const filter = this.inboxFilter;
            return await ResourceManagementClient.discoveryApi.getDiscoveredResources(
                filter.removeDuplicates, filter.onlyLatestJobs, filter.includeIgnored
            ).then(
                response => {
                    this.discoveredResources = response.data;
                }
            ).catch(logRequestError)
        },

        async setInboxFilter (filter: Partial<DiscoveryInboxFilter>) {
            this.inboxFilter = { ...this.inboxFilter, ...filter };
            return this.getDiscoveredResources();
        },

        /** Ignoring applies to the devices, i.e. to their results in all jobs, also in jobs that run later */
        async ignoreDiscoveredResources (resultIds: string[], ignored: boolean) {
            await ResourceManagementClient.discoveryApi.ignoreDiscoveredResources({ resultIds, ignored })
                .catch(logRequestError);
            return this.getDiscoveredResources();
        },

        /**
         * Deletes results without deleting their jobs. With allOccurrences the devices are removed from the results of
         * all jobs, so that the de-duplicated inbox does not show an older result of the same device instead.
         */
        async deleteDiscoveredResources (resultIds: string[], allOccurrences = true) {
            await ResourceManagementClient.discoveryApi.deleteDiscoveredResources({ resultIds, allOccurrences })
                .catch(logRequestError);
            return Promise.all([this.getDiscoveredResources(), this.getDiscoveryJobs()]);
        },

        async getDiscoveryJobs () {

            return await ResourceManagementClient.discoveryApi.getDiscoveryJobs().then(
                response => {
                    this.discoveryJobs = response.data;
                }
            ).catch(logRequestError)
        },

        async updateStore () {
            if (this.apiState === ApiState.INIT) {
                this.apiState = ApiState.LOADING;
            } else {
                this.apiState = ApiState.UPDATING;
            }

            return Promise.all([
                this.getDrivers(),
                this.getDiscoveredResources(),
                this.getDiscoveryJobs(),
            ]).then(() => {
                this.apiState = ApiState.LOADED;
                console.log("discoveryStore updated")
            }).catch((e) => {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update discoveryStore: ", e)
            });
        },
    },
});

