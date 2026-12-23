import {createPinia, setActivePinia} from 'pinia';
import {beforeEach, describe, expect, it, vi} from 'vitest';

const getServicesOfUser = vi.hoisted(() => vi.fn());
const getResource = vi.hoisted(() => vi.fn());
vi.mock('@/api/service-management/service-management-client', () => ({default: {
  serviceInstancesApi: {getServicesOfUser},
  serviceInstancesGroupsApi: {getServiceInstanceGroups: () => Promise.resolve({data: []})},
}}));
vi.mock('@/api/resource-management/resource-management-client', () => ({default: {resourcesApi: {getResource}}}));
vi.mock('@/api/restApiHelper', () => ({default: vi.fn()}));

import ApiState from '@/api/apiState.js';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {i18n} from '@/utils/i18n';

describe('a failed request is not the same as "not found"', () => {
  beforeEach(() => setActivePinia(createPinia()));

  it('services: tells whether the list was loaded and keeps the old one', async () => {
    const store = useServiceInstancesStore();
    getServicesOfUser.mockResolvedValueOnce({data: [{id: 'a'}]});
    expect(await store.updateStore()).toBe(true);
    expect(store.apiState).toBe(ApiState.LOADED);

    getServicesOfUser.mockRejectedValueOnce(new Error('network'));
    expect(await store.updateStore()).toBe(false);
    expect(store.apiState).toBe(ApiState.ERROR);
    expect(store.services).toHaveLength(1);
  });

  it.each([[404, false], [403, false], [500, true], [undefined, true]])('device: status %s, failed %s', async (status, failed) => {
    const store = useResourceDevicesStore();
    getResource.mockRejectedValueOnce({response: status && {status}});
    expect(await store.getResourceById('d')).toBeUndefined();
    expect(Boolean(store.failedDevices.d)).toBe(failed);
  });
});

describe('counts', () => {
  it.each([[0, '0 devices.'], [1, '1 device.'], [5006, '5,006 devices.']])('%s', (count, text) => {
    expect(i18n.t('devices.intro', {count: count.toLocaleString('en')}, count)).toBe(text);
  });
});
