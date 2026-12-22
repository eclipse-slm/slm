import type {
    ChangeControlSettings,
    ChangeRequest,
    MyPermissions,
    RiskClass,
} from "@/api/service-management/client";

/*
 * Presentation and permission helpers for change requests. The server enforces every rule (agents never approve,
 * nobody decides on their own request, four eyes, ...); these helpers only decide which buttons the UI offers.
 */

export const CHANGE_REQUEST_STATES: string[] = [
    'DRAFT', 'SUBMITTED', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'EXECUTING', 'SUCCEEDED', 'FAILED',
];

/** States in which nothing happens any more. */
const FINAL_STATES = ['REJECTED', 'WITHDRAWN', 'SUCCEEDED', 'FAILED'];

/** States that still need someone to act: the default filter of the overview. */
export const OPEN_STATES = ['DRAFT', 'SUBMITTED', 'APPROVED', 'EXECUTING'];

export function isFinalState(state?: string | null): boolean {
    return !!state && FINAL_STATES.includes(state);
}

export function changeRequestStateColor(state?: string | null): string {
    switch (state) {
        case 'DRAFT': return 'grey';
        case 'SUBMITTED': return 'info';
        case 'APPROVED': return 'teal';
        case 'REJECTED': return 'error';
        case 'WITHDRAWN': return 'grey-darken-1';
        case 'EXECUTING': return 'primary';
        case 'SUCCEEDED': return 'success';
        case 'FAILED': return 'error';
        default: return 'grey';
    }
}

export function changeRequestStateIcon(state?: string | null): string {
    switch (state) {
        case 'DRAFT': return 'mdi-pencil-outline';
        case 'SUBMITTED': return 'mdi-account-clock-outline';
        case 'APPROVED': return 'mdi-check-decagram-outline';
        case 'REJECTED': return 'mdi-close-octagon-outline';
        case 'WITHDRAWN': return 'mdi-undo-variant';
        case 'EXECUTING': return 'mdi-run-fast';
        case 'SUCCEEDED': return 'mdi-check-circle-outline';
        case 'FAILED': return 'mdi-alert-circle-outline';
        default: return 'mdi-help-circle-outline';
    }
}

export function changeRequestActionIcon(action?: string | null): string {
    switch (action) {
        case 'DEPLOY': return 'mdi-rocket-launch-outline';
        case 'UPDATE': return 'mdi-update';
        case 'ROLLBACK': return 'mdi-history';
        case 'UNDEPLOY': return 'mdi-delete-outline';
        case 'LOCAL_CHANGE': return 'mdi-chip';
        case 'RESOURCE_JOB': return 'mdi-cog-play-outline';
        case 'FIRMWARE_UPDATE': return 'mdi-memory';
        default: return 'mdi-help-circle-outline';
    }
}

export function requesterIcon(type?: string | null): string {
    switch (type) {
        case 'AGENT': return 'mdi-robot-outline';
        case 'SYSTEM': return 'mdi-cog-outline';
        default: return 'mdi-account-outline';
    }
}

export function evidenceStatusIcon(status?: string | null): string {
    switch (status) {
        case 'PASSED': return 'mdi-check-circle';
        case 'FAILED': return 'mdi-close-circle';
        case 'PENDING': return 'mdi-progress-clock';
        default: return 'mdi-help-circle-outline';
    }
}

export function evidenceStatusColor(status?: string | null): string {
    switch (status) {
        case 'PASSED': return 'success';
        case 'FAILED': return 'error';
        case 'PENDING': return 'info';
        default: return 'grey';
    }
}

/** Colour of a risk class chip: the higher the level, the hotter, relative to the highest known level. */
export function riskClassColor(level: number | undefined | null, riskClasses: RiskClass[] = []): string {
    if (level === undefined || level === null) return 'grey';
    const levels = riskClasses.map(rc => rc.level ?? 0);
    const max = Math.max(level, ...levels, 1);
    const ratio = level / max;
    if (ratio >= 0.75) return 'error';
    if (ratio >= 0.5) return 'deep-orange';
    if (ratio > 0) return 'amber-darken-2';
    return 'success';
}

export function riskClassLabel(level: number | undefined | null, riskClasses: RiskClass[] = []): string {
    if (level === undefined || level === null) return '–';
    const riskClass = riskClasses.find(rc => rc.level === level);
    return riskClass?.name ? `${level} · ${riskClass.name}` : `Class ${level}`;
}

export function formatChangeRequestDate(time?: string | Date | null): string {
    if (!time) return '';
    return new Date(time).toLocaleString('de-DE');
}

export function shortId(id?: string | null): string {
    return id ? id.substring(0, 8) : '';
}

/** Distinct persons that approved (policy approvals do not count toward the required approvals). */
export function humanApprovalCount(cr: ChangeRequest): number {
    const refs = new Set((cr.approvals ?? [])
        .filter(a => a.approverType === 'HUMAN' && a.decision === 'APPROVED')
        .map(a => a.approverRef));
    return refs.size;
}

/** "1 of 2 approvals", or the policy that approved it. */
export function approvalProgressText(cr: ChangeRequest): string {
    const policy = (cr.approvals ?? []).find(a => a.approverType === 'POLICY' && a.decision === 'APPROVED');
    if (policy && humanApprovalCount(cr) === 0) {
        return `Approved by policy${policy.approverName || policy.approverRef ? ` (${policy.approverName || policy.approverRef})` : ''}`;
    }
    const required = cr.requiredApprovals ?? 0;
    if (required <= 0) return 'No approval required';
    const given = humanApprovalCount(cr);
    return `${given} of ${required} approval${required === 1 ? '' : 's'}`;
}

export interface ChangeRequestActions {
    submit: boolean;
    approve: boolean;
    reject: boolean;
    /** Risk classes the approver may raise the request to (only higher ones they may also approve). */
    raiseTo: number[];
    withdraw: boolean;
    execute: boolean;
    confirmReview: boolean;
}

const NO_ACTIONS: ChangeRequestActions = {
    submit: false, approve: false, reject: false, raiseTo: [], withdraw: false, execute: false, confirmReview: false,
};

/**
 * Which actions the UI offers for a change request to the current user. Mirrors the server rules so that buttons
 * that would be refused are not shown; the server stays the authority.
 */
export function availableActions(
    cr: ChangeRequest | null | undefined,
    perms: MyPermissions | null | undefined,
    userId: string | null | undefined,
    settings?: ChangeControlSettings | null,
    riskClasses: RiskClass[] = [],
): ChangeRequestActions {
    if (!cr || !perms || cr.archived) return {...NO_ACTIONS};
    const agent = !!perms.agent;
    const admin = !!perms.admin;
    const isRequester = !!userId && cr.requester?.subject === userId;
    const approvable = perms.approvableRiskClasses ?? [];
    const decidedByMe = !!userId && (cr.approvals ?? [])
        .some(a => a.approverType === 'HUMAN' && a.approverRef === userId);
    const mayApproveClass = cr.riskClass !== undefined && cr.riskClass !== null && approvable.includes(cr.riskClass);

    const mayDecide = cr.state === 'SUBMITTED' && !agent && !!userId && !isRequester && !decidedByMe && mayApproveClass;
    const requesterOrAdmin = isRequester || admin;

    const raiseTo = mayDecide
        ? riskClasses
            .map(rc => rc.level)
            .filter((level): level is number => level !== undefined && level > (cr.riskClass ?? 0) && approvable.includes(level))
            .sort((a, b) => a - b)
        : [];

    return {
        submit: cr.state === 'DRAFT' && requesterOrAdmin,
        approve: mayDecide,
        reject: mayDecide,
        raiseTo,
        withdraw: ['DRAFT', 'SUBMITTED', 'APPROVED'].includes(cr.state ?? '') && requesterOrAdmin,
        execute: cr.state === 'APPROVED' && !agent && (!!perms.operator || admin) && !settings?.executeOnApproval,
        confirmReview: cr.reviewStatus === 'PENDING' && !agent && mayApproveClass,
    };
}

/** Whether the request waits for a decision of the current user (for highlighting in lists). */
export function awaitsMyDecision(
    cr: ChangeRequest, perms: MyPermissions | null | undefined, userId: string | null | undefined,
): boolean {
    return availableActions(cr, perms, userId).approve;
}

/** Whether the user may approve anything at all; the overview defaults to "awaiting my decision" for them. */
export function isApprover(perms: MyPermissions | null | undefined): boolean {
    return !!perms && !perms.agent && (perms.approvableRiskClasses ?? []).length > 0;
}

/** Text of the target of a change request: the service instance if there is one, otherwise the resource. */
export function changeRequestTarget(
    cr: ChangeRequest,
    resolveResource: (id: string) => string | undefined = () => undefined,
    resolveService: (id: string) => string | undefined = () => undefined,
): string {
    const resource = cr.targetResourceId ? (resolveResource(cr.targetResourceId) ?? shortId(cr.targetResourceId)) : '';
    const service = cr.targetServiceInstanceId
        ? (resolveService(cr.targetServiceInstanceId) ?? shortId(cr.targetServiceInstanceId))
        : '';
    if (service && resource) return `${service} @ ${resource}`;
    return service || resource || '–';
}

/** Whether a diff reference can be shown as a link. */
export function isLink(ref?: string | null): boolean {
    return !!ref && /^https?:\/\//i.test(ref);
}

/** Lines of a unified diff with a CSS class per line kind. */
export function diffLines(diffText?: string | null): { text: string, kind: 'add' | 'del' | 'hunk' | 'meta' | 'ctx' }[] {
    if (!diffText) return [];
    return diffText.split('\n').map(text => {
        if (text.startsWith('+++') || text.startsWith('---') || text.startsWith('diff ') || text.startsWith('index ')) {
            return {text, kind: 'meta' as const};
        }
        if (text.startsWith('@@')) return {text, kind: 'hunk' as const};
        if (text.startsWith('+')) return {text, kind: 'add' as const};
        if (text.startsWith('-')) return {text, kind: 'del' as const};
        return {text, kind: 'ctx' as const};
    });
}

/** Header with which the server marks a 409 that means "this operation needs an approved change request". */
const CHANGE_REQUEST_REQUIRED_HEADER = 'slm-change-request-required';

/** True if the error is the rejection by change control, not some other conflict (e.g. a job already running). */
export function isChangeRequestRequired(error: unknown): boolean {
    const response = (error as { response?: { status?: number, headers?: Record<string, unknown> } } | null)?.response;
    if (response?.status !== 409 || !response.headers) return false;
    const headers = response.headers as Record<string, unknown> & { get?: (name: string) => unknown };
    const value = typeof headers.get === 'function'
        ? headers.get(CHANGE_REQUEST_REQUIRED_HEADER)
        : headers[CHANGE_REQUEST_REQUIRED_HEADER];
    return String(value).toLowerCase() === 'true';
}

/** The server's explanation of a rejection, if it sent one. */
export function errorMessage(error: unknown): string | null {
    const data = (error as { response?: { data?: { message?: string, detail?: string } } } | null)?.response?.data;
    return data?.message || data?.detail || null;
}
