import type {AnsibleJobStatus} from "@/api/ansible-service/client";

export const JOB_STATUSES: AnsibleJobStatus[] = [
    'PENDING', 'PREPARING', 'RUNNING', 'SUCCESSFUL', 'FAILED', 'CANCELED', 'TIMED_OUT',
] as AnsibleJobStatus[];

const FINAL_STATUSES = ['SUCCESSFUL', 'FAILED', 'CANCELED', 'TIMED_OUT'];

export function isFinalJobStatus(status?: string | null): boolean {
    return !!status && FINAL_STATUSES.includes(status);
}

export function jobStatusTone(status?: string | null): 'success' | 'warning' | 'error' | 'info' | 'neutral' {
    switch (status) {
        case 'PREPARING':
        case 'RUNNING': return 'info';
        case 'SUCCESSFUL': return 'success';
        case 'FAILED':
        case 'TIMED_OUT': return 'error';
        default: return 'neutral';
    }
}

export function jobStatusIcon(status?: string | null): string {
    switch (status) {
        case 'PENDING': return 'mdi-timer-sand-empty';
        case 'PREPARING': return 'mdi-cog-sync-outline';
        case 'RUNNING': return 'mdi-progress-clock';
        case 'SUCCESSFUL': return 'mdi-check';
        case 'FAILED': return 'mdi-alert-circle-outline';
        case 'CANCELED': return 'mdi-cancel';
        case 'TIMED_OUT': return 'mdi-clock-alert-outline';
        default: return 'mdi-help-circle-outline';
    }
}

export function formatJobDate(time?: string | Date | null, seconds = true): string {
    if (!time) return '';
    return new Date(time).toLocaleString('en-UK', {
        year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', ...(seconds ? {second: '2-digit'} : {}),
    });
}

/** Duration of a job in ms: started to finished, or started to now while it is still running. */
export function jobDurationMs(job: {startedAt?: string | Date | null, finishedAt?: string | Date | null}, now = Date.now()): number | null {
    if (!job.startedAt) return null;
    const end = job.finishedAt ? new Date(job.finishedAt).getTime() : now;
    return Math.max(0, end - new Date(job.startedAt).getTime());
}

export function formatDuration(ms: number | null): string {
    if (ms === null) return '';
    const totalSeconds = Math.floor(ms / 1000);
    const hours = Math.floor(totalSeconds / 3600);
    const minutes = Math.floor((totalSeconds / 60) % 60);
    const seconds = totalSeconds % 60;
    if (hours > 0) return `${hours}h ${minutes}m ${seconds}s`;
    return minutes > 0 ? `${minutes}m ${seconds}s` : `${seconds}s`;
}
