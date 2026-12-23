import {describe, expect, it} from 'vitest'
import type {GatedResourceJob} from '@/api/resource-management/client'
import {changeRequestDraftOf, isAwaitingApproval} from './resourceJobProposal'

const job = (values: object) => values as GatedResourceJob

describe('resourceJobProposal', () => {
    it('only jobs in state AWAITING_APPROVAL need a change request', () => {
        expect(isAwaitingApproval(job({state: 'AWAITING_APPROVAL'}))).toBe(true)
        expect(isAwaitingApproval(job({state: 'WAITING'}))).toBe(false)
        expect(isAwaitingApproval(null)).toBe(false)
    })

    it('names the job as target', () => {
        expect(changeRequestDraftOf(job({id: '7', kind: 'CAPABILITY_INSTALL', subject: 'Docker'}), 'Install capability'))
            .toEqual({action: 'RESOURCE_JOB', targetRef: 'resource-job:7', title: 'Install capability Docker'})
        expect(changeRequestDraftOf(job({id: '8', kind: 'FIRMWARE_UPDATE', subject: 'Firmware', toVersion: '2.0'}), 'Update firmware'))
            .toEqual({action: 'FIRMWARE_UPDATE', targetRef: 'resource-job:8', title: 'Update firmware Firmware 2.0'})
    })
})
