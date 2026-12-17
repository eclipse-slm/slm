import {describe, expect, it} from 'vitest'
import {gatedJobId, gatedJobStateColor, isWaitingForProductionWindow} from './gatedJob'

describe('gatedJob', () => {
    it('a 200 response does not wait', () => {
        const response = {status: 200, headers: {}}
        expect(isWaitingForProductionWindow(response)).toBe(false)
        expect(gatedJobId(response)).toBeNull()
    })

    it('a 202 response waits and yields the id of the Location header', () => {
        const response = {status: 202, headers: {location: '/services/gated-jobs/4f1c2d3e-0000-4000-8000-000000000001'}}
        expect(isWaitingForProductionWindow(response)).toBe(true)
        expect(gatedJobId(response)).toBe('4f1c2d3e-0000-4000-8000-000000000001')
    })

    it('reads the header case-insensitively and through an AxiosHeaders-like getter', () => {
        expect(gatedJobId({status: 202, headers: {Location: '/services/gated-jobs/abc/'}})).toBe('abc')
        const headers = {get: (name: string) => (name === 'location' ? '/services/gated-jobs/xyz' : undefined)}
        expect(gatedJobId({status: 202, headers})).toBe('xyz')
    })

    it('a 202 without Location still waits but has no id', () => {
        const response = {status: 202}
        expect(isWaitingForProductionWindow(response)).toBe(true)
        expect(gatedJobId(response)).toBeNull()
        expect(gatedJobId({status: 202, headers: {location: ''}})).toBeNull()
    })

    it('handles a missing response', () => {
        expect(isWaitingForProductionWindow(undefined)).toBe(false)
        expect(gatedJobId(null)).toBeNull()
    })

    it('maps states to colors', () => {
        expect(gatedJobStateColor('WAITING')).toBe('info')
        expect(gatedJobStateColor('FAILED')).toBe('error')
        expect(gatedJobStateColor(undefined)).toBe('grey')
    })
})
