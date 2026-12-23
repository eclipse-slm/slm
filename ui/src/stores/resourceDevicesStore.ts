import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {useDeviceNamesStore} from "@/stores/deviceNamesStore";
import {JSONPath} from "jsonpath-plus";
import type {
    ConnectionTypeDTO,
    FirmwareUpdateJob,
    Location as ResourceLocation,
    Profiler,
    ResourceDTO,
    ResourceType,
    UpdateInformationResource,
} from "@/api/resource-management/client";

// retries of the submodel values of a device after 503 (overload of the Resource Management)
const MAX_SUBMODEL_VALUES_RETRIES = 1;

/**
 * Submodel values of one resource, keyed by submodel idShort. The API declares the response as string,
 * but it arrives as parsed JSON (e.g. { Nameplate: { valuesOnlyMap: {...} } }).
 */
type ResourceSubmodelValues = Record<string, Record<string, unknown>>;

// idShorts of the submodels whose values the device details show
export const DEVICE_VIEW_SUBMODEL_ID_SHORTS = ['Nameplate', 'DeviceInfo'];

interface ResourceDevicesStoreState{
    apiState: number,
    /** Devices whose last request failed for another reason than "not found" or "no access" */
    failedDevices: Record<string, boolean>,

    /** Devices that were opened, by id. There is no list of all devices: use resourceQueryApi, deviceNamesStore or DeviceSelect. */
    devices: Record<string, ResourceDTO>,
    /** Counts the changes of devices, so open lists know when to load again. */
    revision: number,

    resourceTypes: ResourceType[],
    resourceAASValues: Record<string, ResourceSubmodelValues>
    resourceConnectionTypes: ConnectionTypeDTO[],
    locations: ResourceLocation[],
    profiler: Profiler[],

    firmwareUpdateInformationOfResources: Record<string, UpdateInformationResource>
    firmwareUpdateJobsOfResources: Record<string, FirmwareUpdateJob[]>
}

// Always the same objects: components watch them, a new one per call would let them update endlessly
const NO_FIRMWARE_INFORMATION: UpdateInformationResource = Object.freeze({});
const NO_FIRMWARE_JOBS = Object.freeze([]) as unknown as FirmwareUpdateJob[];

export const useResourceDevicesStore = defineStore('resourceDevicesStore', {
    state:():ResourceDevicesStoreState => ({
        apiState: ApiState.INIT,
        failedDevices: {},

        devices: {},
        revision: 0,

        resourceTypes: [],
        resourceAASValues: {},
        resourceConnectionTypes: [],
        locations: [],
        profiler: [],

        firmwareUpdateInformationOfResources: {},
        firmwareUpdateJobsOfResources: {}
    }),
    getters: {
        resourceById: (state) => (resourceId?: string | null): ResourceDTO | undefined => {
            return resourceId ? state.devices[resourceId] : undefined
        },

        locationById: (state) => (locationId?: string | null) => {
            return state.locations.find(location => location.id === locationId)
        },

        firmwareUpdateInformationOfResource: (state) => (resourceId: string): UpdateInformationResource => {
            return state.firmwareUpdateInformationOfResources[resourceId] ?? NO_FIRMWARE_INFORMATION;
        },

        firmwareUpdateJobsOfResource: (state) => (resourceId: string): FirmwareUpdateJob[] => {
            return state.firmwareUpdateJobsOfResources[resourceId] ?? NO_FIRMWARE_JOBS;
        },
    },

    actions: {
        addOrUpdateResource(resource: ResourceDTO) {
            this.devices[resource.id] = resource;
            useDeviceNamesStore().remember([resource]);
            this.revision++;
        },
        deleteResource(resourceId: string) {
            delete this.devices[resourceId];
            delete this.resourceAASValues[resourceId];
            delete this.firmwareUpdateInformationOfResources[resourceId];
            delete this.firmwareUpdateJobsOfResources[resourceId];
            useDeviceNamesStore().forget(resourceId);
            this.revision++;
        },

        /** Loads the device; undefined if it does not exist, is not accessible or could not be loaded. */
        async getResourceById (resourceId: string): Promise<ResourceDTO | undefined> {
            delete this.failedDevices[resourceId];
            try {
                const response = await ResourceManagementClient.resourcesApi.getResource(resourceId);
                if (response.data) {
                    this.addOrUpdateResource(response.data);
                }
                return response.data;
            } catch (e) {
                logRequestError(e)
                const status = (e as { response?: { status?: number } })?.response?.status;
                if (status !== 403 && status !== 404) {
                    this.failedDevices[resourceId] = true;
                }
                return undefined;
            }
        },

        /** Loads the device with everything its page shows. */
        async loadDevice (resourceId: string) {
            const [resource] = await Promise.all([
                this.getResourceById(resourceId),
                this.getResourceAasValues(resourceId),
                this.getFirmwareUpdateInformationOfResource(resourceId),
            ]);
            return resource;
        },

        /** After an event: a device that was opened is loaded again, lists only learn that something changed. */
        async refreshDevice (resourceId: string) {
            if (this.devices[resourceId]) {
                await this.loadDevice(resourceId);
            } else {
                this.revision++;
            }
        },

        // Only the submodels the device views read (getResourceSubmodelByIdShort,
        // getSubmodelElementValueOfResourceSubmodel): the values of the other submodels of a device, e.g. those of
        // other servers, can be large and are not needed here
        async getResourceAasValues (resourceId: string) {
            // 503 + Retry-After: the Resource Management refused submodels because of overload and does not
            // answer with an incomplete result; try again once after the given time, keep the old values meanwhile
            for (let attempt = 0; attempt <= MAX_SUBMODEL_VALUES_RETRIES; attempt++) {
                try {
                    const response = await ResourceManagementClient.submodelsApi.getResourceSubmodelValues(
                        resourceId, DEVICE_VIEW_SUBMODEL_ID_SHORTS)
                    this.resourceAASValues[resourceId] = response.data;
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

        async getLocations() {
            return await  ResourceManagementClient.locationApi.getLocations()
                .then(
                    result => {
                        if (result.data)
                            this.locations = result.data;
                    }
                )
                .catch(logRequestError)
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
                    this.resourceTypes = [];
                })
        },

        async updateStore () {
            if (this.apiState === ApiState.INIT) {
                this.apiState = ApiState.LOADING;
            } else {
                this.apiState = ApiState.UPDATING;
            }

            return Promise.all([
                this.getLocations(),
                this.getProfiler(),
                this.getRemoteConnectionTypes(),
            ]).then(() => {
                this.apiState = ApiState.LOADED;
                this.revision++;
                console.log("resourceDevicesStore updated")
            }).catch((e) => {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update resourceDevicesStore: ", e)
            });
        },
    },
});

