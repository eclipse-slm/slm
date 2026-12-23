import {beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'

const api = vi.hoisted(() => ({
    getAutonomyPolicies: vi.fn(),
    getAutonomyLevel: vi.fn(),
    setAutonomyLevel: vi.fn(),
    getGlobalAutonomyLevel: vi.fn(),
    setGlobalAutonomyLevel: vi.fn(),
    createAutonomyPolicy: vi.fn(),
}))

vi.mock('@/api/service-management/service-management-client', () => ({
    default: {autonomyPoliciesApi: api},
}))

import ApiState from '@/api/apiState'
import {
    completeSpec,
    isRaise,
    normalizeSpec,
    requestErrorMessage,
    scopeSize,
    useAutonomyPoliciesStore,
} from '@/stores/autonomyPoliciesStore'

describe('autonomyPoliciesStore', () => {
    beforeEach(() => {
        setActivePinia(createPinia())
        vi.resetAllMocks()
    })

    it('loads the policies with their autonomy levels', async () => {
        api.getAutonomyPolicies.mockResolvedValue({data: [{policyId: 'p1', version: 1}, {policyId: 'p2', version: 3}]})
        api.getAutonomyLevel.mockImplementation(async (id: string) => ({data: {policyId: id, level: id === 'p1' ? 'ENVELOPE' : 'PROPOSE_ONLY'}}))
        const store = useAutonomyPoliciesStore()

        await store.loadPolicies()

        expect(store.apiState).toBe(ApiState.LOADED)
        expect(store.policies).toHaveLength(2)
        expect(store.levelOf('p1')?.level).toBe('ENVELOPE')
        expect(store.levelOf('p2')?.level).toBe('PROPOSE_ONLY')
    })

    it('keeps the list if a single level cannot be loaded', async () => {
        api.getAutonomyPolicies.mockResolvedValue({data: [{policyId: 'p1'}]})
        api.getAutonomyLevel.mockRejectedValue(new Error('boom'))
        const store = useAutonomyPoliciesStore()

        await store.loadPolicies()

        expect(store.apiState).toBe(ApiState.LOADED)
        expect(store.levelOf('p1')).toBeUndefined()
    })

    it('setLevel stores the new level and passes the reason', async () => {
        api.setAutonomyLevel.mockResolvedValue({data: {policyId: 'p1', level: 'PROPOSE_ONLY', reason: 'incident'}})
        const store = useAutonomyPoliciesStore()

        await store.setLevel('p1', 'PROPOSE_ONLY', 'incident')

        expect(api.setAutonomyLevel).toHaveBeenCalledWith('p1', {level: 'PROPOSE_ONLY', reason: 'incident'})
        expect(store.levelOf('p1')?.level).toBe('PROPOSE_ONLY')
    })

    it('loads and switches the global autonomy level', async () => {
        api.getAutonomyPolicies.mockResolvedValue({data: []})
        api.getGlobalAutonomyLevel.mockResolvedValue({data: {level: 'ENVELOPE'}})
        api.setGlobalAutonomyLevel.mockResolvedValue({data: {level: 'PROPOSE_ONLY', reason: 'incident'}})
        const store = useAutonomyPoliciesStore()

        await store.loadPolicies()
        expect(store.globalLevel?.level).toBe('ENVELOPE')

        await store.setGlobalLevel('PROPOSE_ONLY', 'incident')
        expect(api.setGlobalAutonomyLevel).toHaveBeenCalledWith({level: 'PROPOSE_ONLY', reason: 'incident'})
        expect(store.globalLevel?.level).toBe('PROPOSE_ONLY')
    })

    it('setLevel rejects with the backend error, the level stays', async () => {
        api.setAutonomyLevel.mockRejectedValue({response: {status: 403, data: {message: 'Not allowed to raise the autonomy level'}}})
        const store = useAutonomyPoliciesStore()

        await expect(store.setLevel('p1', 'ENVELOPE')).rejects.toBeDefined()
        expect(store.levelOf('p1')).toBeUndefined()
    })
})

describe('autonomy policy helpers', () => {
    it('isRaise compares the level order', () => {
        expect(isRaise('PROPOSE_ONLY', 'ENVELOPE')).toBe(true)
        expect(isRaise('ENVELOPE', 'PROPOSE_ONLY')).toBe(false)
        expect(isRaise(undefined, 'PROPOSE_ONLY')).toBe(false)
    })

    it('requestErrorMessage prefers the message of the error body', () => {
        expect(requestErrorMessage({response: {status: 409, data: {message: 'Scope overlaps with approved policy x', error: 'Conflict'}}}))
            .toBe('Scope overlaps with approved policy x')
        expect(requestErrorMessage({response: {status: 403, data: {error: 'Forbidden'}}})).toBe('403 Forbidden')
        expect(requestErrorMessage({message: 'Network Error'})).toBe('Network Error')
    })

    it('normalizeSpec drops empty numbers and trims texts', () => {
        const spec = completeSpec(undefined)
        spec.name = '  Line limits '
        spec.scope!.resourceIds = ['r1']
        spec.envelope!.maxRiskClass = '' as unknown as number
        spec.envelope!.allowedChanges = [{key: ' speed ', min: 1, max: '' as unknown as number, maxStep: 5, allowedValues: []}]
        spec.envelope!.requiredEvidence = [{type: ' test ', status: 'PASSED'}]
        spec.review!.notifyUserIds = [' u1 ', '']

        const normalized = normalizeSpec(spec)

        expect(normalized.name).toBe('Line limits')
        expect(normalized.description).toBeUndefined()
        expect(normalized.envelope?.maxRiskClass).toBeUndefined()
        expect(normalized.envelope?.allowedChanges).toEqual([{key: 'speed', min: 1, max: undefined, maxStep: 5, allowedValues: undefined}])
        expect(normalized.envelope?.requiredEvidence).toEqual([{type: 'test', status: 'PASSED'}])
        expect(normalized.review?.notifyUserIds).toEqual(['u1'])
        expect(scopeSize(normalized)).toBe(1)
    })

    it('scope by service offering: counted, kept, and left out when empty', () => {
        const spec = completeSpec({name: 'p', scope: {serviceOfferingIds: ['o1']}})
        expect(spec.scope?.serviceOfferingIds).toEqual(['o1'])
        expect(spec.scope?.resourceIds).toEqual([])
        expect(scopeSize(spec)).toBe(1)
        expect(normalizeSpec(spec).scope?.serviceOfferingIds).toEqual(['o1'])

        const withoutOfferings = completeSpec({name: 'p', scope: {resourceIds: ['r1']}})
        expect(withoutOfferings.scope?.serviceOfferingIds).toEqual([])
        expect(normalizeSpec(withoutOfferings).scope).toEqual({resourceIds: ['r1'], serviceInstanceIds: [], serviceOfferingIds: undefined})
        expect(JSON.stringify(normalizeSpec(withoutOfferings).scope)).not.toContain('serviceOfferingIds')
    })

    it('maxTargets of rollouts: kept as number, left out when empty', () => {
        const spec = completeSpec({name: 'p', envelope: {maxTargets: 5}})
        expect(spec.envelope?.maxTargets).toBe(5)
        expect(normalizeSpec(spec).envelope?.maxTargets).toBe(5)

        spec.envelope!.maxTargets = '' as unknown as number
        expect(normalizeSpec(spec).envelope?.maxTargets).toBeUndefined()
        expect(JSON.stringify(normalizeSpec(spec).envelope)).not.toContain('maxTargets')
    })

    it('firmware is limited by the version jump, numeric limits are left out', () => {
        const spec = normalizeSpec({name: 'p', envelope: {allowedActions: ['FIRMWARE_UPDATE'], allowedChanges: [
            {key: ' firmware ', maxVersionJump: 'MINOR', min: 1, allowedValues: []},
            {key: 'timeout', max: 3},
        ]}})
        expect(spec.envelope?.allowedChanges?.[0]).toEqual({key: 'firmware', maxVersionJump: 'MINOR', allowedValues: undefined})
        expect(spec.envelope?.allowedChanges?.[1]).not.toHaveProperty('maxVersionJump')
    })

    it('completeSpec copies the spec deeply', () => {
        const original = {name: 'p', scope: {resourceIds: ['r1']}, envelope: {maxRiskClass: 2, allowedChanges: [{key: 'k', allowedValues: ['a']}]}}
        const copy = completeSpec(original)
        copy.scope!.resourceIds!.push('r2')
        copy.envelope!.allowedChanges![0].allowedValues!.push('b')

        expect(original.scope.resourceIds).toEqual(['r1'])
        expect(original.envelope.allowedChanges[0].allowedValues).toEqual(['a'])
        expect(copy.envelope?.rateLimit).toEqual({})
        expect(copy.review?.onOverdue).toBe('LOWER_TO_PROPOSE_ONLY')
    })
})
