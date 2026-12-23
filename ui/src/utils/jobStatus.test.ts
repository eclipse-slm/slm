import {describe, expect, it} from 'vitest'
import {formatDuration, jobDurationMs} from '@/utils/jobStatus'

describe('job duration', () => {
    it('counts up to now while the job runs and is unknown before it starts', () => {
        expect(jobDurationMs({}, 1000)).toBeNull()
        expect(jobDurationMs({startedAt: '1970-01-01T00:00:01Z'}, 63_000)).toBe(62_000)
        expect(jobDurationMs({startedAt: '1970-01-01T00:00:01Z', finishedAt: '1970-01-01T00:00:05Z'}, 63_000)).toBe(4_000)
    })

    it('is shown with the units that matter', () => {
        expect(formatDuration(null)).toBe('')
        expect(formatDuration(9_500)).toBe('9s')
        expect(formatDuration(62_000)).toBe('1m 2s')
        expect(formatDuration(3_661_000)).toBe('1h 1m 1s')
    })
})
