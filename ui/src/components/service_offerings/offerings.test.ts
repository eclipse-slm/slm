import {describe, expect, it} from 'vitest';
import {filterOfferings, NO_FILTER, versionsByDate} from './offerings';

const offerings = [
    {id: 'a', name: 'Grafana', shortDescription: 'Dashboards', serviceCategoryId: 1, serviceVendorId: 'v1'},
    {id: 'b', name: 'Mosquitto', shortDescription: 'MQTT broker', serviceCategoryId: 2, serviceVendorId: 'v2'},
    {id: 'c', name: 'Node-RED', serviceCategoryId: 3, serviceVendorId: 'v1'},
];
const ids = (filter: object) => filterOfferings(offerings, {...NO_FILTER, ...filter}).map(o => o.id);

describe('filterOfferings', () => {
    it('returns everything without a filter', () => {
        expect(ids({})).toEqual(['a', 'b', 'c']);
    });

    it('searches name and short description without regard to case', () => {
        expect(ids({text: ' mqtt '})).toEqual(['b']);
        expect(ids({text: 'node'})).toEqual(['c']);
    });

    it('combines several categories with the vendor', () => {
        expect(ids({categoryIds: [1, 2]})).toEqual(['a', 'b']);
        expect(ids({categoryIds: [1, 2], vendorId: 'v2'})).toEqual(['b']);
    });
});

describe('versionsByDate', () => {
    it('puts the newest version first and keeps the list unchanged', () => {
        const versions = [{id: '1', created: '2026-01-01'}, {id: '2', created: '2026-03-01'}, {id: '3', created: '2026-02-01'}];
        expect(versionsByDate(versions).map(v => v.id)).toEqual(['2', '3', '1']);
        expect(versions[0].id).toBe('1');
        expect(versionsByDate(null)).toEqual([]);
    });
});
