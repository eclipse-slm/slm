import {beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'

const api = vi.hoisted(() => ({getGatedResourceJobs: vi.fn(), cancelGatedResourceJob: vi.fn()}))
const info = vi.hoisted(() => vi.fn())

vi.mock('@/api/resource-management/resource-management-client', () => ({default: {gatedResourceJobsApi: api}}))
vi.mock('@/utils/toast', () => ({useToast: () => ({info})}))

import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore'

describe('gatedResourceJobsStore', () => {
    beforeEach(() => {
        setActivePinia(createPinia())
        vi.clearAllMocks()
        api.getGatedResourceJobs.mockImplementation(async (state: string) => ({data: state === 'WAITING' ? [{id: 'a'}] : []}))
    })

    it('notices only jobs that wait', async () => {
        const store = useGatedResourceJobsStore()
        expect(store.noticeIfWaiting({status: 200})).toBe(false)
        expect(info).not.toHaveBeenCalled()

        expect(store.noticeIfWaiting({status: 202})).toBe(true)
        expect(info).toHaveBeenCalledOnce()
        await vi.waitFor(() => expect(store.waitingJobs).toHaveLength(1))
    })

    it('asks for a change request if the job needs an approval', async () => {
        const store = useGatedResourceJobsStore()
        const job = {id: 'b', state: 'AWAITING_APPROVAL'}
        api.getGatedResourceJobs.mockImplementation(async (state: string) => ({data: state === 'WAITING' ? [{id: 'a'}] : [job]}))

        expect(store.noticeIfWaiting({status: 202, data: job})).toBe(true)

        expect(info).not.toHaveBeenCalled()
        expect(store.proposal).toEqual({job, justRequested: true})
        await vi.waitFor(() => expect(store.waitingJobs.map(waiting => waiting.id)).toEqual(['b', 'a']))
        store.closeProposal()
        expect(store.proposal).toBeNull()
    })

    it('reloads after a cancel and keeps the list if loading fails', async () => {
        const store = useGatedResourceJobsStore()
        store.waitingJobs = [{id: 'a'}, {id: 'b'}]
        api.getGatedResourceJobs.mockRejectedValue(new Error('down'))
        vi.spyOn(console, 'error').mockImplementation(() => undefined)

        await store.cancel('a')

        expect(api.cancelGatedResourceJob).toHaveBeenCalledWith('a')
        expect(store.waitingJobs).toEqual([{id: 'b'}])
    })
})
