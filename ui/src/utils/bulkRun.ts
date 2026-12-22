import {computed, onScopeDispose, ref} from 'vue';
import updateToken from '@/utils/updateToken';

/** Result of one start: the job runs, or it waits for an approval or for the production window of the device. */
export type BulkResult = 'started' | 'waiting-approval' | 'waiting-window';
export type BulkState = 'queued' | 'running' | BulkResult | 'failed' | 'not-started';

export interface BulkEntry {
    id: string;
    state: BulkState;
    /** Why the start was refused. */
    message?: string;
}

/** Every start uses the token of the user and the page has to stay open, so the number of devices is limited. */
export const MAX_BULK_DEVICES = 200;
const MAX_FAILED_SHARE = 0.05;
const MIN_FAILURES = 2;

/** One refused start does not stop a run, from the second on it stops above 5 % of all devices. */
export function tooManyFailures(failed: number, total: number): boolean {
    return failed >= MIN_FAILURES && failed > total * MAX_FAILED_SHARE;
}

/** Reason of a refused request in the words of the service, otherwise its status. */
export function requestErrorText(error: unknown): string {
    const {response, message} = error as {response?: {status?: number, data?: {message?: string, detail?: string}}, message?: string};
    return response?.data?.message || response?.data?.detail || message || `HTTP ${response?.status ?? '?'}`;
}

/**
 * Starts the same action on several devices, strictly one after the other. A failure counts when the start was refused;
 * jobs that fail later are shown on the jobs page.
 */
export function useBulkRun(start: (id: string) => Promise<BulkResult>) {
    const entries = ref<BulkEntry[]>([]);
    const running = ref(false);
    const stoppedBy = ref<'user' | 'failures' | undefined>();

    const count = (...states: BulkState[]) => entries.value.filter(entry => states.includes(entry.state)).length;
    const failed = computed(() => count('failed'));
    const done = computed(() => entries.value.length - count('queued', 'running', 'not-started'));

    const warnOnLeave = (event: BeforeUnloadEvent) => event.preventDefault();

    async function run(ids: string[]) {
        if (running.value || ids.length > MAX_BULK_DEVICES) {
            return;
        }
        entries.value = ids.map(id => ({id, state: 'queued'}));
        stoppedBy.value = undefined;
        running.value = true;
        window.addEventListener('beforeunload', warnOnLeave);
        try {
            for (const entry of entries.value) {
                if (stoppedBy.value) {
                    entry.state = 'not-started';
                    continue;
                }
                entry.state = 'running';
                try {
                    await updateToken();
                    entry.state = await start(entry.id);
                } catch (e) {
                    entry.state = 'failed';
                    entry.message = requestErrorText(e);
                    if (tooManyFailures(failed.value, ids.length)) {
                        stoppedBy.value ??= 'failures';
                    }
                }
            }
        } finally {
            running.value = false;
            window.removeEventListener('beforeunload', warnOnLeave);
        }
    }

    /** The start in progress is finished, the remaining devices are not started. */
    function cancel() {
        if (running.value) {
            stoppedBy.value = 'user';
        }
    }

    onScopeDispose(cancel);

    return {entries, running, stoppedBy, failed, done, run, cancel};
}
