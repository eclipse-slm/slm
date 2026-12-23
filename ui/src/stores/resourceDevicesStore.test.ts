import {createPinia, setActivePinia} from 'pinia'
import {beforeEach, describe, expect, it, vi} from 'vitest'

vi.mock('@/api/resource-management/resource-management-client', () => ({default: {}}))

import {useResourceDevicesStore} from '@/stores/resourceDevicesStore'

describe('resourceDevicesStore', () => {
    beforeEach(() => setActivePinia(createPinia()))

    it('returns the same empty firmware data on every call, components watch it', () => {
        const store = useResourceDevicesStore()
        expect(store.firmwareUpdateInformationOfResource('a')).toBe(store.firmwareUpdateInformationOfResource('a'))
        expect(store.firmwareUpdateJobsOfResource('a')).toBe(store.firmwareUpdateJobsOfResource('a'))
    })
})
