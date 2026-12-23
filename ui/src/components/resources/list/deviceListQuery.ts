import type {LocationQuery} from 'vue-router';
import type {DeviceFilter, DevicePageRequest, DeviceSort, DeviceState} from '@/api/resource-management/resourceQueryApi';
import {deviceExtensions} from '@/customization/devices';

/** Filters as named in the URL, so a filtered list can be linked and survives going back. */
export const FILTER_PARAMS = {
    q: 'q',
    locationId: 'location',
    product: 'product',
    manufacturer: 'manufacturer',
    capabilityId: 'capability',
    // not "state": the login uses that name, Keycloak refuses to return to a URL that contains it
    state: 'condition',
} as const satisfies Record<CoreFilterKey, string>;

export type CoreFilterKey = Exclude<keyof DeviceFilter, 'extensions'>;
export const FILTER_KEYS = Object.keys(FILTER_PARAMS) as CoreFilterKey[];
/** Read when needed: the module of the extensions may still be loading when this one is. */
const extensionFilters = () => deviceExtensions.filters ?? [];
const extensionSorts = () => deviceExtensions.columns.flatMap(({sort}) => sort ?? []);
const SORTS: DeviceSort[] = ['hostname', 'ip', 'product', 'firmwareVersion', 'location'];
const STATES: DeviceState[] = ['UPDATE_AVAILABLE', 'NO_CAPABILITY', 'NO_LOCATION'];
export const PAGE_SIZE = 50;

const text = (value: LocationQuery[string] | undefined) => (typeof value === 'string' && value !== '' ? value : undefined);

export function requestFromQuery(query: LocationQuery): DevicePageRequest {
    return {
        sort: [...SORTS, ...extensionSorts()].find(sort => sort === query.sort) ?? 'hostname',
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
    return withExtensions(filter, query);
}

/** The filter with these values of the extension filters; unknown filters and values are left out. */
export function withExtensions(filter: DeviceFilter, chosen: Record<string, unknown> | undefined): DeviceFilter {
    const {extensions: _, ...core} = filter;
    const known = extensionFilters().filter(({key, values}) => values.includes(chosen?.[key] as string)).map(({key}) => [key, chosen![key]]);
    return known.length > 0 ? {...core, extensions: Object.fromEntries(known)} : core;
}

/** URL parameters of the filter; the default sorting is left out. */
export function queryFromFilter(filter: DeviceFilter, sort?: DeviceSort, direction?: 'asc' | 'desc'): Record<string, string> {
    const query: Record<string, string> = {};
    for (const key of FILTER_KEYS) {
        if (filter[key]) {
            query[FILTER_PARAMS[key]] = filter[key]!;
        }
    }
    Object.assign(query, withExtensions({}, filter.extensions).extensions);
    if (sort && sort !== 'hostname') {
        query.sort = sort;
    }
    if (direction === 'desc') {
        query.dir = 'desc';
    }
    return query;
}

export const sameFilter = (a: DeviceFilter, b: DeviceFilter) => FILTER_KEYS.every(key => (a[key] ?? '') === (b[key] ?? ''))
    && extensionFilters().every(({key}) => (a.extensions?.[key] ?? '') === (b.extensions?.[key] ?? ''));
export const isFiltered = (filter: DeviceFilter) => !sameFilter(filter, {});
