import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {StoredChangeLogEntry} from "@/api/service-management/client";

export const CHANGE_LOG_PAGE_SIZE = 20;

export interface ChangeLogPage {
    entries: StoredChangeLogEntry[]
    /** Cursor for the next (older) page, null on the last page. */
    nextCursor: number | null
    /** Number of entries stored for the instance. */
    total: number
}

/** Axios lower-cases the header names; a missing or non-numeric header is null. */
export function numberHeader(headers: unknown, name: string): number | null {
    const raw = (headers as Record<string, unknown> | undefined)?.[name.toLowerCase()];
    if (raw === undefined || raw === null || raw === '') {
        return null;
    }
    const value = Number(raw);
    return Number.isFinite(value) ? value : null;
}

/** One page of the change log, newest entries first; pass the cursor of the previous page for older entries. */
export async function loadChangeLogPage(serviceInstanceId: string, cursor: number | null = null,
                                        limit: number = CHANGE_LOG_PAGE_SIZE): Promise<ChangeLogPage> {
    const response = await ServiceManagementClient.serviceInstanceChangeLogApi
        .getChangeLogEntries(serviceInstanceId, limit, cursor ?? undefined, 'desc');
    return {
        entries: response.data ?? [],
        nextCursor: numberHeader(response.headers, 'X-Next-Cursor'),
        total: numberHeader(response.headers, 'X-Total-Count') ?? (response.data ?? []).length,
    };
}

export async function verifyChangeLog(serviceInstanceId: string): Promise<boolean> {
    const response = await ServiceManagementClient.serviceInstanceChangeLogApi.verifyChangeLog(serviceInstanceId);
    return response.data?.valid === true;
}

/** Who did it, e.g. "HUMAN 3b0f… (slm)"; empty if the entry has no actor. */
export function actorLabel(entry: StoredChangeLogEntry): string {
    const actor = entry.entry?.actor;
    if (!actor) {
        return '';
    }
    return `${actor.type ?? ''} ${actor.subject ?? ''}${actor.source ? ` (${actor.source})` : ''}`.trim();
}

/** "1.0.0 → 1.1.0", "→ 1.0.0" for a deploy, empty without versions. */
export function versionChange(entry: StoredChangeLogEntry): string {
    const from = entry.entry?.fromVersion;
    const to = entry.entry?.toVersion;
    if (!from && !to) {
        return '';
    }
    return `${from ?? ''} → ${to ?? ''}`.trim();
}

/** Vuetify colour of the action chip: failures red, the SLM's own operations primary, the rest neutral. */
export function actionColor(entry: StoredChangeLogEntry): string {
    const details = entry.entry?.details ?? {};
    if (details.result === 'FAILED' || details.completionError) {
        return 'error';
    }
    return entry.origin === 'SLM' ? 'primary' : 'secondary';
}
