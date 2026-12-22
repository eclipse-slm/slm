import {describe, expect, it, vi} from 'vitest';
import {params} from '@/api/resource-management/resourceQueryApi';
import {filterFromQuery, isFiltered, queryFromFilter, requestFromQuery, sameFilter} from './deviceListQuery';
import {readViews} from './savedViews';

vi.mock('@/customization/devices', () => ({
    deviceExtensions: {
        columns: [{key: 'rating', titleKey: 'x', component: {}, sort: 'stars'}, {key: 'plain', titleKey: 'x', component: {}}],
        filters: [{key: 'grade', titleKey: 'x', values: ['A', 'B'], valueKey: (value: string) => value}],
        tabs: [],
        bulkActions: [],
        rowActions: () => [],
    },
}));

describe('filters and sort orders of extensions', () => {
    const filter = {q: 'plc', extensions: {grade: 'A'}};

    it('are part of the URL', () => {
        const query = queryFromFilter(filter, 'stars', 'desc');
        expect(query).toEqual({q: 'plc', grade: 'A', sort: 'stars', dir: 'desc'});
        expect(requestFromQuery(query)).toEqual({...filter, sort: 'stars', direction: 'desc', page: 0, size: 50});
    });

    it('are ignored if unknown', () => {
        expect(filterFromQuery({grade: 'Z', other: 'A'})).toEqual({});
        expect(requestFromQuery({sort: 'plain'}).sort).toBe('hostname');
    });

    it('make a difference between filters', () => {
        expect(sameFilter(filter, {q: 'plc'})).toBe(false);
        expect(sameFilter(filter, {q: 'plc', extensions: {grade: 'A'}})).toBe(true);
        expect(isFiltered({extensions: {grade: 'B'}})).toBe(true);
        expect(isFiltered({extensions: {}})).toBe(false);
    });

    it('are kept in saved views', () => {
        const views = [{name: 'x', filter: {product: 'p', extensions: {grade: 'B', other: 'y'}}, sort: 'stars', direction: 'desc'}];
        expect(readViews(JSON.stringify({version: 1, views})))
            .toEqual([{name: 'x', filter: {product: 'p', extensions: {grade: 'B'}}, sort: 'stars', direction: 'desc'}]);
    });

    it('are sent as one parameter', () => {
        expect(params({q: 'plc', extensions: {grade: 'A', color: 'RED'}})).toEqual({q: 'plc', filter: 'grade:A,color:RED'});
        expect(params({q: '', extensions: {}})).toEqual({});
    });
});
