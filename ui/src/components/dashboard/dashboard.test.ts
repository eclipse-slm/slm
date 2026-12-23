import {describe, expect, it} from 'vitest';
import {failedToday, jobsPerDay} from './dashboard';

const now = new Date(2026, 11, 22, 12);
const job = (status: string, day: number, hour = 8) => ({status, finishedAt: new Date(2026, 11, day, hour).toISOString()}) as never;

describe('dashboard', () => {
    it('counts finished jobs per day', () => {
        const days = jobsPerDay([job('SUCCESSFUL', 22), job('FAILED', 22), job('TIMED_OUT', 21, 23), job('RUNNING', 22), job('FAILED', 10)], 3, now);
        expect(days.map(({succeeded, failed}) => [succeeded, failed])).toEqual([[0, 0], [0, 1], [1, 1]]);
    });

    it('finds the jobs that failed today', () => {
        expect(failedToday([job('FAILED', 22), job('FAILED', 21), job('SUCCESSFUL', 22)], now)).toHaveLength(1);
    });
});
