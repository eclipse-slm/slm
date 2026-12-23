import type {GatedJobState} from "@/api/service-management/client";

/** Minimal shape of an axios response, enough to detect a job that waits for a production window. */
export interface JobResponse {
    status?: number;
    headers?: Record<string, unknown> | { get?: (name: string) => unknown };
}

/**
 * Service jobs (deploy, update, rollback, undeploy) answer 202 with the header
 * `Location: /services/gated-jobs/{id}` (body: the gated job) when they wait for the production window of their resource,
 * 200 when they started right away.
 */
export function isWaitingForProductionWindow(response?: JobResponse | null): boolean {
    return response?.status === 202;
}

/** Id of the gated job of a 202 response (last segment of the Location header), null otherwise. */
export function gatedJobId(response?: JobResponse | null): string | null {
    if (!isWaitingForProductionWindow(response)) {
        return null;
    }
    const location = headerValue(response?.headers, 'location');
    if (typeof location !== 'string' || location.trim() === '') {
        return null;
    }
    const segments = location.split('?')[0].split('/').filter(segment => segment !== '');
    return segments.length > 0 ? segments[segments.length - 1] : null;
}

function headerValue(headers: JobResponse['headers'], name: string): unknown {
    if (!headers) {
        return undefined;
    }
    const getter = (headers as { get?: unknown }).get;
    if (typeof getter === 'function') {
        const value = (getter as (n: string) => unknown).call(headers, name);
        if (value !== undefined && value !== null) {
            return value;
        }
    }
    const record = headers as Record<string, unknown>;
    const key = Object.keys(record).find(k => k.toLowerCase() === name);
    return key === undefined ? undefined : record[key];
}

export function gatedJobStateColor(state?: GatedJobState | string | null): string {
    switch (state) {
        case 'WAITING': return 'info';
        case 'AWAITING_APPROVAL': return 'warning';
        case 'STARTING': return 'info';
        case 'STARTED': return 'success';
        case 'TIMED_OUT': return 'orange-darken-2';
        case 'CANCELLED': return 'grey';
        case 'FAILED': return 'error';
        default: return 'grey';
    }
}
