// @vitest-environment jsdom
import {orderColumns} from '@/components/resources/list/useDeviceColumns';
import {beforeEach, describe, expect, it} from 'vitest';
import {ref} from 'vue';
import {FILTER_PARAMS, filterFromQuery, queryFromFilter, requestFromQuery, sameFilter} from './deviceListQuery';
import {readViews, useSavedViews} from './savedViews';

describe('device list query', () => {
    it('reads filter, sorting and page from the URL', () => {
        expect(requestFromQuery({q: 'plc', location: 'l1', condition: 'UPDATE_AVAILABLE', sort: 'ip', dir: 'desc', page: '3'})).toEqual({
            q: 'plc', locationId: 'l1', state: 'UPDATE_AVAILABLE', sort: 'ip', direction: 'desc', page: 2, size: 50,
        });
    });

    it('ignores unknown values', () => {
        expect(requestFromQuery({condition: 'X', sort: 'password', dir: 'up', page: '-4'})).toEqual({
            sort: 'hostname', direction: 'asc', page: 0, size: 50,
        });
    });

    it('uses no URL parameter that the login reserves', () => {
        const reserved = ['state', 'session_state', 'code', 'iss', 'error'];
        expect(Object.values(FILTER_PARAMS).filter(name => reserved.includes(name))).toEqual([]);
    });

    it('writes the same filter back', () => {
        const filter = {q: 'a', product: 'p', manufacturer: 'm', capabilityId: 'c', state: 'NO_LOCATION' as const};
        expect(filterFromQuery(queryFromFilter(filter, 'hostname', 'asc'))).toEqual(filter);
        expect(sameFilter(filter, {...filter, locationId: ''})).toBe(true);
    });
});

describe('saved views', () => {
    beforeEach(() => localStorage.clear());

    it('are kept per user', () => {
        const user = ref<string | undefined>('u1');
        const {save} = useSavedViews(user);
        save({name: 'Line 1', filter: {locationId: 'l1'}});
        expect(useSavedViews(ref('u1')).views.value).toHaveLength(1);
        expect(useSavedViews(ref('u2')).views.value).toHaveLength(0);
    });

    it('ignore damaged or older entries', () => {
        expect(readViews('{')).toEqual([]);
        expect(readViews(JSON.stringify({version: 0, views: [{name: 'x', filter: {}}]}))).toEqual([]);
        expect(readViews(JSON.stringify({version: 1, views: [{name: 'x', filter: {q: 1, product: 'p', other: 'y'}}, {}]})))
            .toEqual([{name: 'x', filter: {product: 'p'}}]);
    });
});

describe('order of the columns', () => {
    it('keeps the stored order, drops unknown and appends new columns', () => {
        expect(orderColumns(['a', 'b', 'c'], 'c,x,a,c')).toEqual(['c', 'a', 'b']);
        expect(orderColumns(['a', 'b'], '')).toEqual(['a', 'b']);
    });
});
