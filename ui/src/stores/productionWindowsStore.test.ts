import {beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'
import ApiState from '@/api/apiState'

const api = vi.hoisted(() => ({
    getProfiles: vi.fn(),
    getAssignments: vi.fn(),
    createProfile: vi.fn(),
    updateProfile: vi.fn(),
    deleteProfile: vi.fn(),
    setAssignments: vi.fn(),
    deleteAssignment: vi.fn(),
    getProductionWindowState: vi.fn(),
}))

vi.mock('@/api/resource-management/resource-management-client', () => ({
    default: {productionWindowsApi: api},
}))

import {useProductionWindowsStore} from '@/stores/productionWindowsStore'

describe('productionWindowsStore', () => {
    beforeEach(() => {
        setActivePinia(createPinia())
        vi.resetAllMocks()
    })

    it('updateStore loads profiles sorted by name, assignments and their window states', async () => {
        api.getProfiles.mockResolvedValue({data: [{id: 'b', name: 'b'}, {id: 'a', name: 'a'}]})
        api.getAssignments.mockResolvedValue({data: [{resourceId: 'r1', profileId: 'a'}, {resourceId: 'r2', profileId: 'a'}]})
        api.getProductionWindowState.mockImplementation((resourceId: string) => resourceId === 'r1'
            ? Promise.resolve({data: {profileId: 'a', open: true, detail: 'maintenance'}})
            : Promise.resolve({data: {open: true, detail: 'no window'}}))
        const store = useProductionWindowsStore()

        await store.updateStore()

        expect(store.apiState).toBe(ApiState.LOADED)
        expect(store.profiles.map(p => p.name)).toEqual(['a', 'b'])
        expect(store.states.r1).toEqual({profileId: 'a', open: true, detail: 'maintenance'})
        expect(store.states.r2).toBeNull()
    })

    it('a failing state request leaves the state unknown', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {})
        api.getProductionWindowState.mockRejectedValue({response: {status: 500}})
        const store = useProductionWindowsStore()

        await store.getState('r1')

        expect('r1' in store.states).toBe(false)
    })

    it('assign sends one bulk request and reloads', async () => {
        api.setAssignments.mockResolvedValue({})
        api.getProfiles.mockResolvedValue({data: []})
        api.getAssignments.mockResolvedValue({data: [{resourceId: 'r1', profileId: 'p'}]})
        api.getProductionWindowState.mockResolvedValue({data: {open: false}})
        const store = useProductionWindowsStore()

        await store.assign(['r1', 'r2'], 'p')

        expect(api.setAssignments).toHaveBeenCalledWith([{resourceId: 'r1', profileId: 'p'}, {resourceId: 'r2', profileId: 'p'}])
        expect(store.assignments).toEqual([{resourceId: 'r1', profileId: 'p'}])
        expect(api.getProductionWindowState).toHaveBeenCalledTimes(2)
    })

    it('keeps a successful delete when the reload fails', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {})
        api.deleteProfile.mockResolvedValue({})
        api.getProfiles.mockRejectedValue(new Error('reload failed'))
        api.getAssignments.mockResolvedValue({data: []})
        const store = useProductionWindowsStore()
        store.profiles = [{id: 'p1', name: 'One'}]

        await store.deleteProfile('p1')

        expect(store.profiles).toEqual([])
    })

    it('updateStore sets ERROR when loading fails', async () => {
        vi.spyOn(console, 'log').mockImplementation(() => {})
        api.getProfiles.mockRejectedValue(new Error('down'))
        api.getAssignments.mockResolvedValue({data: []})
        const store = useProductionWindowsStore()

        await store.updateStore()

        expect(store.apiState).toBe(ApiState.ERROR)
    })
})
