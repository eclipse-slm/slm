import {computed} from 'vue';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import type {DeviceLocation} from '@/api/resource-management/locationsApi';
import {flatten, locationTree, pathText} from '@/utils/locations';

/** Locations as a tree and their full names, e.g. "Plant North › Line 1". */
export function useLocations() {
    const store = useResourceDevicesStore();
    const tree = computed(() => locationTree(store.locations as DeviceLocation[]));
    const nodes = computed(() => flatten(tree.value));
    const byId = computed(() => new Map(nodes.value.map(node => [node.id, node])));
    const locationPath = (id?: string | null) => (id ? pathText(byId.value.get(id)) : undefined);
    return {tree, nodes, byId, locationPath};
}
