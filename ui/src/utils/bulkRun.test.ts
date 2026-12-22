// @vitest-environment jsdom
import {describe, expect, it, vi} from 'vitest';
import {effectScope} from 'vue';

const updateToken = vi.fn(async () => undefined);
vi.mock('@/utils/updateToken', () => ({default: () => updateToken()}));

import {MAX_BULK_DEVICES, tooManyFailures, useBulkRun, type BulkResult} from './bulkRun';

const ids = (count: number) => Array.from({length: count}, (_, i) => `d${i}`);
const bulk = (start: (id: string) => Promise<BulkResult>) => effectScope().run(() => useBulkRun(start))!;

describe('useBulkRun', () => {
    it('starts one after the other with a fresh token', async () => {
        updateToken.mockClear();
        let active = 0;
        let most = 0;
        const run = bulk(async () => {
            most = Math.max(most, ++active);
            await Promise.resolve();
            active--;
            return 'started';
        });
        await run.run(ids(5));
        expect(most).toBe(1);
        expect(updateToken).toHaveBeenCalledTimes(5);
        expect(run.done.value).toBe(5);
    });

    it('keeps the reason of a refusal and goes on after a single one', async () => {
        const run = bulk(async id => {
            if (id === 'd0') {
                throw {response: {status: 409, data: {message: 'Device is busy'}}};
            }
            return 'waiting-window';
        });
        await run.run(ids(3));
        expect(run.entries.value.map(entry => entry.state)).toEqual(['failed', 'waiting-window', 'waiting-window']);
        expect(run.entries.value[0].message).toBe('Device is busy');
    });

    it('stops after too many refusals', async () => {
        const run = bulk(async () => {
            throw new Error('403');
        });
        await run.run(ids(10));
        expect(run.stoppedBy.value).toBe('failures');
        expect(run.failed.value).toBe(2);
        expect(run.entries.value.filter(entry => entry.state === 'not-started')).toHaveLength(8);
    });

    it('does not start the rest after cancel', async () => {
        const run = bulk(async id => {
            if (id === 'd1') {
                run.cancel();
            }
            return 'started';
        });
        await run.run(ids(4));
        expect(run.entries.value.map(entry => entry.state)).toEqual(['started', 'started', 'not-started', 'not-started']);
    });

    it('refuses more devices than allowed', async () => {
        const start = vi.fn(async () => 'started' as const);
        await bulk(start).run(ids(MAX_BULK_DEVICES + 1));
        expect(start).not.toHaveBeenCalled();
    });

    it('counts failures against all devices', () => {
        expect(tooManyFailures(1, 1)).toBe(false);
        expect(tooManyFailures(2, 10)).toBe(true);
        expect(tooManyFailures(10, 200)).toBe(false);
        expect(tooManyFailures(11, 200)).toBe(true);
    });
});
