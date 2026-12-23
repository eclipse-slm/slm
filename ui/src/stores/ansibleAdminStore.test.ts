import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'

const api = vi.hoisted(() => ({
    getStatus: vi.fn(),
    getImages: vi.fn(),
    pullImage: vi.fn(),
    getJobs: vi.fn(),
    cancelJob: vi.fn(),
}))

vi.mock('@/api/ansible-service/ansible-service-client', () => ({
    default: {
        adminApi: {getStatus: api.getStatus, getImages: api.getImages, pullImage: api.pullImage},
        jobsApi: {getJobs: api.getJobs, cancelJob: api.cancelJob},
    },
}))
vi.mock('@/api/restApiHelper', () => ({default: vi.fn()}))

import {useAnsibleAdminStore} from '@/stores/ansibleAdminStore'

const UUID = '3f2b8c1e-5a7d-4e19-9c3a-0b6f4d2e8a11'

describe('ansibleAdminStore', () => {
    beforeEach(() => {
        vi.useFakeTimers()
        setActivePinia(createPinia())
        vi.resetAllMocks()
    })
    afterEach(() => {
        useAnsibleAdminStore().stopPolling()
        vi.useRealTimers()
    })

    it('loadAdminJobs passes filters and sorts newest first', async () => {
        api.getJobs.mockResolvedValue({data: [
            {id: 'a', createdAt: '2026-01-01T00:00:00Z'},
            {id: 'b', createdAt: '2026-01-02T00:00:00Z'},
        ]})
        const store = useAnsibleAdminStore()

        await store.loadAdminJobs({status: 'FAILED', resourceId: UUID, user: ' alice ', since: '1h'})

        const [resourceId, status, user, since] = api.getJobs.mock.calls[0]
        expect(resourceId).toBe(UUID)
        expect(status).toBe('FAILED')
        expect(user).toBe('alice')
        expect(Date.now() - new Date(since).getTime()).toBeCloseTo(3600_000, -3)
        expect(store.jobs.map(j => j.id)).toEqual(['b', 'a'])
    })

    it('loadAdminJobs omits since for "all" and ignores invalid resource ids', async () => {
        api.getJobs.mockResolvedValue({data: []})
        const store = useAnsibleAdminStore()

        await store.loadAdminJobs({status: null, resourceId: 'nope', user: '', since: 'all'})

        expect(api.getJobs).toHaveBeenCalledWith(undefined, undefined, undefined, undefined)
    })

    it('pullImage maps HTTP errors to notices', async () => {
        const store = useAnsibleAdminStore()
        for (const [code, kind] of [[400, 'pull-not-allowed'], [503, 'pull-unavailable'], [409, 'pull-conflict']] as const) {
            api.pullImage.mockRejectedValueOnce({response: {status: code}})
            await store.pullImage('img:1')
            expect(store.notice?.kind).toBe(kind)
        }
    })

    it('pullImage polls images every 3 s until pulling is finished and reports success', async () => {
        api.pullImage.mockResolvedValue({data: {image: 'img:1', state: 'PULLING'}})
        api.getImages
            .mockResolvedValueOnce({data: [{image: 'img:1', pulling: true}]})
            .mockResolvedValueOnce({data: [{image: 'img:1', pulling: false, present: true}]})
        const store = useAnsibleAdminStore()

        await store.pullImage('img:1')
        expect(store.notice?.kind).toBe('pull-started')

        await vi.advanceTimersByTimeAsync(3000)
        expect(store.notice?.kind).toBe('pull-started')
        await vi.advanceTimersByTimeAsync(3000)
        expect(store.notice?.kind).toBe('pull-success')
        expect(store.watchedImages).toEqual([])
        await vi.advanceTimersByTimeAsync(9000)
        expect(api.getImages).toHaveBeenCalledTimes(2)
    })

    it('reports a failed pull with the last pull error', async () => {
        api.pullImage.mockResolvedValue({data: {}})
        api.getImages.mockResolvedValue({data: [{image: 'img:1', pulling: false, lastPullError: 'denied'}]})
        const store = useAnsibleAdminStore()

        await store.pullImage('img:1')
        await vi.advanceTimersByTimeAsync(3000)

        expect(store.notice).toMatchObject({kind: 'pull-failed', detail: 'denied'})
    })

    it('stopPolling clears the refresh timer', async () => {
        api.getJobs.mockResolvedValue({data: []})
        api.getStatus.mockResolvedValue({data: {}})
        api.getImages.mockResolvedValue({data: []})
        const store = useAnsibleAdminStore()

        store.startPolling()
        await vi.advanceTimersByTimeAsync(5000)
        const calls = api.getStatus.mock.calls.length
        store.stopPolling()
        await vi.advanceTimersByTimeAsync(20000)

        expect(api.getStatus.mock.calls.length).toBe(calls)
    })
})
