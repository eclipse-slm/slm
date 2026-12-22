import type {DeviceLocation} from '@/api/resource-management/locationsApi';

export interface LocationNode extends DeviceLocation {
    depth: number;
    /** Names from the top level location down to this one. */
    path: string[];
    children: LocationNode[];
}

const byName = (a: DeviceLocation, b: DeviceLocation) => a.name.localeCompare(b.name, undefined, {numeric: true});

/** Top level locations with their children, sorted by name. A location whose parent is unknown counts as top level. */
export function locationTree(locations: DeviceLocation[]): LocationNode[] {
    const ids = new Set(locations.map(({id}) => id));
    const children = new Map<string, DeviceLocation[]>();
    for (const location of locations) {
        const parent = location.parentId && ids.has(location.parentId) ? location.parentId : '';
        children.set(parent, [...(children.get(parent) ?? []), location]);
    }
    const nodes = (parent: string, path: string[]): LocationNode[] => (children.get(parent) ?? []).sort(byName).map(location => ({
        ...location,
        depth: path.length,
        path: [...path, location.name],
        children: nodes(location.id, [...path, location.name]),
    }));
    return nodes('', []);
}

/** The nodes in the order of the tree: every location is followed by the ones below it. */
export const flatten = (nodes: LocationNode[]): LocationNode[] => nodes.flatMap(node => [node, ...flatten(node.children)]);

export const pathText = (node?: LocationNode) => node?.path.join(' › ');
