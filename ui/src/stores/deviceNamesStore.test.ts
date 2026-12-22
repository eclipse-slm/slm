import {beforeEach, describe, expect, it, vi} from 'vitest';
import {createPinia, setActivePinia} from 'pinia';

const lookup = vi.fn();
vi.mock('@/api/resource-management/resourceQueryApi', () => ({default: {lookup: (ids: string[]) => lookup(ids)}, MAX_LOOKUP_IDS: 2}));
vi.mock('@/api/restApiHelper', () => ({default: vi.fn()}));

import {useDeviceNamesStore} from './deviceNamesStore';

describe('deviceNamesStore', () => {
    beforeEach(() => {
        vi.useFakeTimers();
        setActivePinia(createPinia());
        lookup.mockReset();
        lookup.mockImplementation(async (ids: string[]) => ids.filter(id => id !== 'gone').map(id => ({id, hostname: `host-${id}`})));
    });

    it('collects ids and splits large requests', async () => {
        const store = useDeviceNamesStore();
        ['a', 'b', 'c', 'a'].forEach(id => expect(store.nameOf(id)).toBeUndefined());
        await vi.runAllTimersAsync();
        expect(lookup.mock.calls.map(call => call[0])).toEqual([['a', 'b'], ['c']]);
        expect(store.nameOf('c')).toBe('host-c');
    });

    it('asks only once for an unknown device', async () => {
        const store = useDeviceNamesStore();
        store.nameOf('gone');
        await vi.runAllTimersAsync();
        expect(store.nameOf('gone')).toBeUndefined();
        await vi.runAllTimersAsync();
        expect(lookup).toHaveBeenCalledTimes(1);
    });

    it('asks again after a failed request', async () => {
        lookup.mockRejectedValueOnce(new Error('503'));
        const store = useDeviceNamesStore();
        store.nameOf('a');
        await vi.runAllTimersAsync();
        store.nameOf('a');
        await vi.runAllTimersAsync();
        expect(store.nameOf('a')).toBe('host-a');
    });
});
