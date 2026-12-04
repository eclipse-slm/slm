import type {AnsibleJobStatus} from "@/api/ansible-service/client";

export const JOB_STATUSES: AnsibleJobStatus[] = [
    'PENDING', 'PREPARING', 'RUNNING', 'SUCCESSFUL', 'FAILED', 'CANCELED', 'TIMED_OUT',
] as AnsibleJobStatus[];

const FINAL_STATUSES = ['SUCCESSFUL', 'FAILED', 'CANCELED', 'TIMED_OUT'];

export function isFinalJobStatus(status?: string | null): boolean {
    return !!status && FINAL_STATUSES.includes(status);
}

export function jobStatusColor(status?: string | null): string {
    switch (status) {
        case 'PENDING': return 'grey';
        case 'PREPARING': return 'info';
        case 'RUNNING': return 'primary';
        case 'SUCCESSFUL': return 'success';
        case 'FAILED': return 'error';
        case 'CANCELED': return 'warning';
        case 'TIMED_OUT': return 'orange-darken-2';
        default: return 'grey';
    }
}

export function jobStatusIcon(status?: string | null): string {
    switch (status) {
        case 'PENDING': return 'mdi-timer-sand-empty';
        case 'PREPARING': return 'mdi-cog-sync-outline';
        case 'RUNNING': return 'mdi-run-fast';
        case 'SUCCESSFUL': return 'mdi-check-circle-outline';
        case 'FAILED': return 'mdi-alert-circle-outline';
        case 'CANCELED': return 'mdi-cancel';
        case 'TIMED_OUT': return 'mdi-clock-alert-outline';
        default: return 'mdi-help-circle-outline';
    }
}

export function jobStatusLabel(status?: string | null): string {
    return (status ?? '').replace('_', ' ');
}

export function formatJobDate(time?: string | Date | null): string {
    if (!time) return '';
    return new Date(time).toLocaleString('de-DE');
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

/**
 * Notice for a job whose log was removed by the log retention of the ansible_service (logsPurgedAt set), or null if
 * the log is available. Tells when it was removed and the retention that applied, so a removed log is not mistaken
 * for a job that never wrote one.
 */
export function jobLogPurgedNotice(job?: {logsPurgedAt?: string | Date | null, logRetentionDays?: number | null} | null): string | null {
    if (!job?.logsPurgedAt) return null;
    const days = job.logRetentionDays;
    const retention = days != null && days > 0 ? ` (retention ${days} ${days === 1 ? 'day' : 'days'})` : '';
    return `Log removed by the log retention cleanup on ${formatJobDate(job.logsPurgedAt)}${retention}. `
        + 'Status, times, events and play recap of the job are kept.';
}
