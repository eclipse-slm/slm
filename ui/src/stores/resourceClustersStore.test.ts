import {beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'

const clusterApi = vi.hoisted(() => ({
    getClusterResources: vi.fn(),
    getClusterTypes: vi.fn(),
}))

vi.mock('@/api/resource-management/resource-management-client', () => ({
    default: {clusterApi},
}))

import {useResourceClustersStore} from '@/stores/resourceClustersStore'
import {useDeviceNamesStore} from '@/stores/deviceNamesStore'
import type {Cluster} from '@/api/resource-management/client'

describe('resourceClustersStore', () => {
    beforeEach(() => {
        setActivePinia(createPinia())
        vi.resetAllMocks()
    })

    it('getCluster maps the clusters of the response and resolves member resources', async () => {
        const cluster: Cluster = {
            id: 'cl1',
            name: 'service-name',
            clusterType: 'K3s',
            clusterMemberTypes: [],
            memberResourceIds: ['r1', 'r2'],
            memberMapping: {r1: 'server', r2: 'agent'},
            managed: true,
            metaData: {cluster_name: 'my-cluster', cluster_user: 'admin'},
            capabilityService: null,
        }
        clusterApi.getClusterResources.mockResolvedValue({data: [cluster]})
        useDeviceNamesStore().$patch({devices: {r1: {id: 'r1', hostname: 'host-1', ip: '10.0.0.1'}, r2: null}})

        const store = useResourceClustersStore()
        await store.getCluster()

        expect(store.clusters).toHaveLength(1)
        const mapped = store.clusters[0]
        expect(mapped.id).toBe('cl1')
        expect(mapped.name).toBe('my-cluster')
        expect(mapped.username).toBe('admin')
        expect(mapped.namespace).toBe('-')
        expect(mapped.isManaged).toBe(true)
        expect(mapped.nodeCount).toBe(2)
        expect(mapped.nodes).toEqual([
            {ID: 'r1', Node: 'host-1', Address: '10.0.0.1'},
            {ID: 'r2', Node: 'r2', Address: ''},
        ])
    })

    it('getCluster clears clusters when the response is empty', async () => {
        clusterApi.getClusterResources.mockResolvedValue({data: []})
        const store = useResourceClustersStore()
        store.clusters = [{id: 'old'} as never]

        await store.getCluster()

        expect(store.clusters).toEqual([])
    })
})
