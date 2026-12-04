import {describe, expect, it} from 'vitest'
import {formatJobDate, jobLogPurgedNotice} from '@/utils/jobStatus'

describe('jobLogPurgedNotice', () => {
    it('is null while the log is available', () => {
        expect(jobLogPurgedNotice(null)).toBeNull()
        expect(jobLogPurgedNotice({})).toBeNull()
        expect(jobLogPurgedNotice({logsPurgedAt: null, logRetentionDays: 90})).toBeNull()
    })

    it('names the cleanup date and the retention', () => {
        const purgedAt = '2026-03-04T03:45:00Z'
        const notice = jobLogPurgedNotice({logsPurgedAt: purgedAt, logRetentionDays: 90})

        expect(notice).toContain('Log removed by the log retention cleanup')
        expect(notice).toContain(formatJobDate(purgedAt))
        expect(notice).toContain('(retention 90 days)')
    })

    it('uses the singular for one day and omits an unknown retention', () => {
        expect(jobLogPurgedNotice({logsPurgedAt: '2026-03-04T03:45:00Z', logRetentionDays: 1})).toContain('(retention 1 day)')
        expect(jobLogPurgedNotice({logsPurgedAt: '2026-03-04T03:45:00Z'})).not.toContain('(retention')
        expect(jobLogPurgedNotice({logsPurgedAt: '2026-03-04T03:45:00Z', logRetentionDays: 0})).not.toContain('(retention')
    })
})
