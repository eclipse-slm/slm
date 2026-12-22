import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {mapWithConcurrency} from "@/utils/mapWithConcurrency";
import {JSONPath} from "jsonpath-plus";
import type {
    AssetAdministrationShell,
    ConnectionTypeDTO,
    FirmwareUpdateJob,
    Location as ResourceLocation,
    Profiler,
    ResourceDTO,
    ResourceType,
    UpdateInformationResource,
} from "@/api/resource-management/client";

/** Upper bound of concurrent per-resource requests (submodel values, update information). */
const MAX_PARALLEL_RESOURCE_REQUESTS = 4;
// retries of the submodel values of a device after 503 (overload of the Resource Management)
const MAX_SUBMODEL_VALUES_RETRIES = 1;

/** Resource as held in the store; markedForDelete is a UI-only flag. */
type StoredResource = ResourceDTO & { markedForDelete?: boolean };

/**
 * Submodel values of one resource, keyed by submodel idShort. The API declares the response as string,
 * but it arrives as parsed JSON (e.g. { Nameplate: { valuesOnlyMap: {...} } }).
 */
type ResourceSubmodelValues = Record<string, Record<string, unknown>>;

// idShorts of the submodels whose values the device list and the device details show
export const DEVICE_VIEW_SUBMODEL_ID_SHORTS = ['Nameplate', 'DeviceInfo'];

interface ResourceDevicesStoreState{
    apiState: number,

    resources: StoredResource[],
    resourceTypes: ResourceType[],
    resourceAasDescriptors: AssetAdministrationShell[],
    resourceAASValues: Record<string, ResourceSubmodelValues>
    resourceConnectionTypes: ConnectionTypeDTO[],
    locations: ResourceLocation[],
    profiler: Profiler[],

    firmwareUpdateInformationOfResources: Record<string, UpdateInformationResource>
    firmwareUpdateJobsOfResources: Record<string, FirmwareUpdateJob[]>
}

export const useResourceDevicesStore = defineStore('resourceDevicesStore', {
    persist: true,
    state:():ResourceDevicesStoreState => ({
        apiState: ApiState.INIT,

        resources: [],
        resourceTypes: [],
        resourceAasDescriptors: [],
        resourceAASValues: {},
        resourceConnectionTypes: [],
        locations: [],
        profiler: [],

        firmwareUpdateInformationOfResources: {},
        firmwareUpdateJobsOfResources: {}
    }),
    getters: {
        resourceById: (state) => (resourceId) => {
            return state.resources.find(resource => resource.id === resourceId)
        },

        nonClusterResources: (state) => {
            if (state.resources === undefined) {
                return []
            } else {
                return state.resources.filter(prop => {
                    return !prop.clusterMember
                })
            }
        },

        firmwareUpdateInformationOfResource: (state) => (resourceId) => {
            if (state.firmwareUpdateInformationOfResources[resourceId]) {
                return state.firmwareUpdateInformationOfResources[resourceId]
            } else {
                return {}
            }
        },

        firmwareUpdateJobsOfResource: (state) => (resourceId) => {
            if (state.firmwareUpdateJobsOfResources[resourceId]) {
                return state.firmwareUpdateJobsOfResources[resourceId]
            } else {
                return []
            }
        },
    },

    actions: {
        addOrUpdateResource(resource) {
            if (this.resources === undefined) {
                this.resources = [];
            }
            const index = this.resources.findIndex(r => r.id === resource.id);
            if (index !== -1) {
                this.resources = this.resources.filter(r => r.id !== resource.id);
            }
            this.resources.push(resource);
        },
        deleteResource(resourceId: string) {
            this.resources = this.resources.filter(resource => resource.id !== resourceId)
        },

        setResources(newResources){
            try {
                if (this.resources !== undefined) {
                    const markedForDeleteResources = this.resources.filter((res) => res.markedForDelete === true)

                    // Assure markedForDelete Property is not overwritten by polling
                    for (const markedForDeleteResource of markedForDeleteResources) {
                        const resourceToUpdate = newResources.find((res) => res.id === markedForDeleteResource.id)
                        if (resourceToUpdate !== undefined) {
                            resourceToUpdate.markedForDelete = true
                        }
                    }
                }
            } catch (e) {
                console.log(e)
            }
            this.resources = newResources
        },

        setResourceMarkedForDelete(resource){
            const filteredRes = this.resources.find(obj => obj.id === resource.id)
            filteredRes.markedForDelete = true
        },

        async getResourceById (resourceId: string) {
            return await ResourceManagementClient.resourcesApi.getResource(resourceId)
                .then(
                    response => {
                        if (response.data){
                            const resource = response.data
                            this.addOrUpdateResource(resource)
                            return this.getFirmwareUpdateInformationOfResource(resource.id);
                        }

                    })
                .catch(e => {
                    console.log(e)
                    this.setResources([]);
                })
        },

        async getResourcesFromBackend () {
            return await ResourceManagementClient.resourcesApi.getResources()
                .then(
                    response => {
                        if (response.data){
                            const resources = response.data
                            this.setResources(resources)
                            return this.getFirmwareUpdateInformationOfAllResources();
                        }

                    })
                .catch(e => {
                    console.log(e)
                    this.setResources([]);
                })
        },

        // Only the submodels the device views read (getResourceSubmodelByIdShort,
        // getSubmodelElementValueOfResourceSubmodel): the values of the other submodels of a device, e.g. those of
        // other servers, can be large and are not needed here
        async getResourceAasValues () {
            return await mapWithConcurrency(this.resources, MAX_PARALLEL_RESOURCE_REQUESTS, async (resource) => {
                // 503 + Retry-After: the Resource Management refused submodels because of overload and does not
                // answer with an incomplete result; try again once after the given time, keep the old values meanwhile
                for (let attempt = 0; attempt <= MAX_SUBMODEL_VALUES_RETRIES; attempt++) {
                    try {
                        const response = await ResourceManagementClient.submodelsApi.getResourceSubmodelValues(
                            resource.id, DEVICE_VIEW_SUBMODEL_ID_SHORTS)
                        this.resourceAASValues[resource.id] = response.data;
                        return;
                    } catch (e: unknown) {
                        const response = (e as { response?: { status?: number, headers?: Record<string, unknown> } })?.response
                        if (response?.status === 503 && attempt < MAX_SUBMODEL_VALUES_RETRIES) {
                            const retryAfter = Number(response.headers?.["retry-after"])
                            const seconds = Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(retryAfter, 10) : 2
                            await new Promise(resolve => setTimeout(resolve, seconds * 1000))
                            continue
                        }
                        logRequestError(e)
                        return
                    }
                }
            });
        },

        getResourceSubmodelByIdShort (resourceId, submodelIdShort) {
            try {
                const submodel =this.resourceAASValues[resourceId][submodelIdShort]
                return submodel
            } catch {
                return "N/A"
            }
        },

        getSubmodelElementValueOfResourceSubmodel (resourceId, submodelIdShort, submodelElementJsonPath) {
            try {
                let value = JSONPath({path: submodelElementJsonPath, json: this.resourceAASValues[resourceId][submodelIdShort]["valuesOnlyMap"], wrap: true})[0];
                if (value == undefined) {
                    value = "N/A";
                }
                return value
            } catch {
                return "N/A"
            }
        },

        async getFirmwareUpdateInformationOfAllResources() {
            return await mapWithConcurrency(this.resources, MAX_PARALLEL_RESOURCE_REQUESTS, async (resource) => {
                await ResourceManagementClient.resourcesUpdatesApi.getUpdateInformationOfResource(resource.id).then(
                    response => {
                        this.firmwareUpdateInformationOfResources[resource.id] = response.data;
                    }
                ).catch(logRequestError)
            });
        },

        async getFirmwareUpdateInformationOfResource(resourceId: string) {
            return await ResourceManagementClient.resourcesUpdatesApi.getUpdateInformationOfResource(resourceId).then(
                    response => {
                        this.firmwareUpdateInformationOfResources[resourceId] = response.data;
                    }
                ).catch(logRequestError)
        },

        async getFirmwareUpdateJobsOfResource(resourceId: string) {
            return await ResourceManagementClient.resourcesUpdatesApi.getFirmwareUpdateJobsOfResource(resourceId).then(
                response => {
                    this.firmwareUpdateJobsOfResources[resourceId] = response.data;
                    return response.data;
                }
            ).catch(logRequestError)
        },

        async getResourceAasDescriptors () {
            return await ResourceManagementClient.aasApi.getResourceAASDescriptors().then(
                response => {
                    this.resourceAasDescriptors = response.data;
                }
            ).catch(logRequestError)
        },

        async getLocations() {
            return await  ResourceManagementClient.locationApi.getLocations()
                .then(
                    result => {
                        if (result.data)
                            this.locations = result.data;
                    }
                )
                .catch(e => {
                    console.debug(e)
                    this.locations = [];
                })
        },

        async getProfiler() {
            return await  ResourceManagementClient.profilerApi.getProfilers()
                .then(
                    response => {
                        if (response.data){
                            this.profiler = response.data;
                        }
                    }
                )
                .catch(e => {
                    console.debug(e)
                    this.profiler = [];
                })
        },

        async getRemoteConnectionTypes() {
            return await ResourceManagementClient.resourcesApi.getRemoteConnectionTypes()
                .then(
                    response => {
                        if(response.data){
                            this.resourceConnectionTypes = response.data;
                        }
                    }
                )
                .catch(e => {
                    console.error(e)
                    this.resourceConnectionTypes = [];
                })
        },

        async getResourceTypes() {
            return await ResourceManagementClient.resourceTypesApi.getResourceTypes()
                .then(
                    response => {
                        if (response.data){
                            this.resourceTypes = response.data;
                        }
                    }
                )
                .catch(e => {
                    console.debug(e)
                    this.profiler = [];
                })
        },

        async updateStore () {
            if (this.apiState === ApiState.INIT) {
                this.apiState = ApiState.LOADING;
            } else {
                this.apiState = ApiState.UPDATING;
            }

            return Promise.all([
                this.getResourcesFromBackend(),
                this.getResourceAasDescriptors(),
                this.getResourceAasValues(),
                this.getLocations(),
                this.getProfiler(),
                this.getRemoteConnectionTypes(),
            ]).then(() => {
                this.apiState = ApiState.LOADED;
                console.log("resourceDevicesStore updated")
            }).catch((e) => {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update resourceDevicesStore: ", e)
            });
        },
    },
});

