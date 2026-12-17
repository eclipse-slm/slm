import type {AutonomyPolicyStatus} from "@/api/service-management/client";

/** First characters of a content hash (the full hash is shown as tooltip). */
export function shortHash(hash: string | undefined, length = 12): string {
    if (!hash) return '';
    const value = hash.includes(':') ? hash.substring(hash.indexOf(':') + 1) : hash;
    return value.substring(0, length);
}

export function statusColor(status: AutonomyPolicyStatus | undefined): string {
    switch (status) {
        case 'APPROVED':
            return 'success';
        case 'DRAFT':
            return 'info';
        case 'REVOKED':
            return 'error';
        default:
            return 'grey';
    }
}

export function formatAutonomyDate(value: string | undefined): string {
    if (!value) return '';
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? value : date.toLocaleString();
}
