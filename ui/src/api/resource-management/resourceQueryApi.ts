import axios from 'axios';
import type {ResourceDTO} from '@/api/resource-management/client';

/** Device of the list: the fields of the resource plus what the list shows and filters by. */
export type DeviceItem = ResourceDTO & {
    product?: string | null;
    manufacturer?: string | null;
    /** Newer firmware version, empty if no update is known. */
    availableFirmwareVersion?: string | null;
};

export type DeviceState = 'UPDATE_AVAILABLE' | 'NO_CAPABILITY' | 'NO_LOCATION';
/** Built-in sort orders; extensions of the server add more. */
export type DeviceSort = 'hostname' | 'ip' | 'product' | 'firmwareVersion' | 'location' | (string & {});

export interface DeviceFilter {
    q?: string;
    locationId?: string;
    product?: string;
    manufacturer?: string;
    capabilityId?: string;
    state?: DeviceState;
    /** Values of the filters of extensions by their keys. */
    extensions?: Record<string, string>;
}

export interface DevicePageRequest extends DeviceFilter {
    sort?: DeviceSort;
    direction?: 'asc' | 'desc';
    page?: number;
    size?: number;
}

export interface DevicePage {
    items: DeviceItem[];
    total: number;
    page: number;
    size: number;
}

export interface FacetValue {
    value: string;
    count: number;
}

export interface FacetId {
    id: string;
    count: number;
}

export interface DeviceFacets {
    products: FacetValue[];
    manufacturers: FacetValue[];
    capabilities: FacetId[];
    locations: FacetId[];
    states: {value: DeviceState, count: number}[];
    /** Filters of extensions by their keys, values in the order of the server. */
    extensions?: Record<string, FacetValue[]>;
}

export interface DeviceName {
    id: string;
    hostname?: string | null;
    ip?: string | null;
}

export interface DeviceSummary {
    total: number;
    updateAvailable: number;
    withoutLocation: number;
    withoutCapability: number;
    locations: {locationId: string, devices: number, updateAvailable: number}[];
    updates: {product: string, version: string, devices: number}[];
}

export interface BulkLocationResult {
    changed: number;
    skipped: {id: string, reason: string}[];
}

/** Largest number of ids of one lookup request. */
export const MAX_LOOKUP_IDS = 1000;

const BASE = '/resource-management/resources';

/** Empty values are no filter; filters of extensions are sent as `filter=key:value,key:value`. */
export function params({extensions, ...request}: DevicePageRequest) {
    const filter = Object.entries(extensions ?? {}).map(entry => entry.join(':')).join(',');
    return Object.fromEntries(Object.entries({...request, filter}).filter(([, value]) => value !== undefined && value !== null && value !== ''));
}

/** Queries over all devices of the user; the server filters, sorts and pages. */
export default {
    async query(request: DevicePageRequest, signal?: AbortSignal): Promise<DevicePage> {
        return (await axios.get(`${BASE}/query`, {params: params(request), signal})).data;
    },
    async facets(filter: DeviceFilter, signal?: AbortSignal): Promise<DeviceFacets> {
        return (await axios.get(`${BASE}/query/facets`, {params: params(filter), signal})).data;
    },
    async ids(filter: DeviceFilter): Promise<{ids: string[], total: number, truncated: boolean}> {
        return (await axios.get(`${BASE}/query/ids`, {params: params(filter)})).data;
    },
    async lookup(ids: string[]): Promise<DeviceName[]> {
        return (await axios.post(`${BASE}/lookup`, {ids})).data;
    },
    async summary(): Promise<DeviceSummary> {
        return (await axios.get(`${BASE}/summary`)).data;
    },
    async setLocation(target: {ids: string[]} | {filter: DeviceFilter}, locationId: string | null): Promise<BulkLocationResult> {
        return (await axios.put(`${BASE}/bulk/location`, {...target, locationId})).data;
    },
};
