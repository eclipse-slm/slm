import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {useDeviceNamesStore} from "@/stores/deviceNamesStore";
import type {
    CapabilityServiceStatus,
    Cluster,
    ClusterMemberType,
    GetCapabilities200ResponseInner,
} from "@/api/resource-management/client";

/** Cluster as shown in the UI, flattened from the Cluster model of the resource management API. */
interface ResourceCluster {
    id: string,
    name: string,
    project: string,
    clusterType: string,
    clusterMemberTypes: ClusterMemberType[],
    nodeCount: number | string,
    /** Member resources in the shape of the former Consul nodes (Node = hostname, Address = IP, ID = resource id) */
    nodes: ClusterNode[],
    memberMapping: Record<string, string>,
    isManaged: boolean,
    metaData: Record<string, string>,
    namespace: string,
    username: string,
    status: CapabilityServiceStatus,
}

interface ClusterNode {
    ID: string,
    Node: string,
    Address: string,
}

interface ResourcesClustersStoreState{
    apiState: number,

    clusters: ResourceCluster[],
    selectedClusterForDelete: ResourceCluster | null,
    selectedClusterForScale: ResourceCluster | null,
    availableClusterTypes: GetCapabilities200ResponseInner[],
}

export const useResourceClustersStore = defineStore('resourcesClustersStore', {
    state:():ResourcesClustersStoreState => ({
        apiState: ApiState.INIT,

        clusters: [],

        selectedClusterForDelete: null,
        selectedClusterForScale: null,
        availableClusterTypes: [],
    }),

    getters: {
        clusterById: (state) => (id) => {
            return state.clusters.find(cluster => cluster.id === id)
        },
    },

    actions: {
        async getCluster () {
            try{
                const response = await ResourceManagementClient.clusterApi.getClusterResources();
                const names = useDeviceNamesStore()
                await names.ensure((response.data ?? []).flatMap((cluster: Cluster) => cluster.memberResourceIds ?? []))
                const receivedClusters: ResourceCluster[] = (response.data ?? []).map((cluster: Cluster) => {
                    const metaData = cluster.metaData ?? {}
                    const nodes: ClusterNode[] = (cluster.memberResourceIds ?? []).map(resourceId => {
                        const resource = names.devices[resourceId]
                        return {ID: resourceId, Node: resource?.hostname ?? resourceId, Address: resource?.ip ?? ''}
                    })
                    return {
                        id: cluster.id ?? '',
                        name: metaData['cluster_name'] ? metaData['cluster_name'] : (cluster.name ?? ''),
                        project: 'fabos',
                        clusterType: cluster.clusterType ?? '',
                        clusterMemberTypes: cluster.clusterMemberTypes ?? [],
                        nodeCount: nodes.length > 0 ? nodes.length : 'externally managed',
                        nodes: nodes,
                        memberMapping: cluster.memberMapping ?? {},
                        isManaged: cluster.managed ?? false,
                        metaData: metaData,
                        namespace: metaData['namespace'] ? metaData['namespace'] : '-',
                        username: metaData['cluster_user'] ? metaData['cluster_user'] : '-',
                        status: cluster.capabilityService?.status as CapabilityServiceStatus,
                    }
                })
                this.clusters = receivedClusters
            } catch (e) {
                logRequestError(e)
                return [];
            }

        },

        async getClusterTypes () {
            return await ResourceManagementClient.clusterApi.getClusterTypes()
                .then(response => {
                    if(response.data && response.data.length > 0) {
                        const receivedClusterTypes = response.data;
                        if (receivedClusterTypes === undefined) {
                            this.availableClusterTypes = []
                        } else {
                            this.availableClusterTypes = receivedClusterTypes
                        }
                    }
                }).catch(logRequestError)
        },

        async updateStore () {
            return Promise.all([
                this.getCluster(),
                this.getClusterTypes()
            ]).then(() => {
                this.apiState = ApiState.LOADED;
                console.log("resourceClustersStore updated")
            }).catch((e) => {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update resourceClustersStore: ", e)
            });
        },
    },
});

