import type {LocationQuery} from 'vue-router';
import type {DeviceFilter, DevicePageRequest, DeviceSort, DeviceState} from '@/api/resource-management/resourceQueryApi';

/** Filters as named in the URL, so a filtered list can be linked and survives going back. */
const FILTER_PARAMS = {
    q: 'q',
    locationId: 'location',
    product: 'product',
    manufacturer: 'manufacturer',
    capabilityId: 'capability',
    state: 'state',
} as const satisfies Record<keyof DeviceFilter, string>;

export const FILTER_KEYS = Object.keys(FILTER_PARAMS) as (keyof DeviceFilter)[];
const SORTS: DeviceSort[] = ['hostname', 'ip', 'product', 'firmwareVersion', 'location'];
const STATES: DeviceState[] = ['UPDATE_AVAILABLE', 'NO_CAPABILITY', 'NO_LOCATION'];
export const PAGE_SIZE = 50;

const text = (value: LocationQuery[string] | undefined) => (typeof value === 'string' && value !== '' ? value : undefined);

export function requestFromQuery(query: LocationQuery): DevicePageRequest {
    return {
        sort: SORTS.find(sort => sort === query.sort) ?? 'hostname',
        direction: query.dir === 'desc' ? 'desc' : 'asc',
        page: Math.max(0, (Number.parseInt(text(query.page) ?? '1', 10) || 1) - 1),
        size: PAGE_SIZE,
        ...filterFromQuery(query),
    };
}

export function filterFromQuery(query: LocationQuery): DeviceFilter {
    const filter: DeviceFilter = {};
    for (const key of FILTER_KEYS) {
        const value = text(query[FILTER_PARAMS[key]]);
        if (value !== undefined && (key !== 'state' || STATES.includes(value as DeviceState))) {
            (filter as Record<string, string>)[key] = value;
        }
    }
    return filter;
}

/** URL parameters of the filter; the default sorting is left out. */
export function queryFromFilter(filter: DeviceFilter, sort?: DeviceSort, direction?: 'asc' | 'desc'): Record<string, string> {
    const query: Record<string, string> = {};
    for (const key of FILTER_KEYS) {
        if (filter[key]) {
            query[FILTER_PARAMS[key]] = filter[key]!;
        }
    }
    if (sort && sort !== 'hostname') {
        query.sort = sort;
    }
    if (direction === 'desc') {
        query.dir = 'desc';
    }
    return query;
}

export const sameFilter = (a: DeviceFilter, b: DeviceFilter) => FILTER_KEYS.every(key => (a[key] ?? '') === (b[key] ?? ''));
export const isFiltered = (filter: DeviceFilter) => !sameFilter(filter, {});
