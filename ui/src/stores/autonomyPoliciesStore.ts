import {defineStore} from "pinia";
import ApiState from "@/api/apiState";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {
    AllowedChange,
    AutonomyAuditEntry,
    AutonomyEvaluation,
    AutonomyLevel,
    AutonomyLevelState,
    AutonomyPolicy,
    AutonomyPolicySpec,
    ChangeProposal,
    Envelope,
    RateLimit,
    Review,
} from "@/api/service-management/client";

/** Id of the row of the global level (its audit entries are read like those of a policy). */
export const GLOBAL_AUTONOMY_LEVEL_ID = '00000000-0000-0000-0000-000000000000';

/** Order of the autonomy levels, lowest first (raising needs slm-admin, lowering is allowed for everybody). */
export const AUTONOMY_LEVELS: AutonomyLevel[] = ['PROPOSE_ONLY', 'ENVELOPE'];

export function isRaise(from: AutonomyLevel | undefined, to: AutonomyLevel): boolean {
    return AUTONOMY_LEVELS.indexOf(to) > AUTONOMY_LEVELS.indexOf(from ?? 'PROPOSE_ONLY');
}

export function autonomyLevelColor(level: AutonomyLevel | undefined): string {
    switch (level) {
        case 'ENVELOPE':
            return 'warning';
        default:
            return 'success';
    }
}

/**
 * Message of a failed request: the backend returns the reason of 400/403/409 in the message of the Spring error body.
 */
export function requestErrorMessage(error: unknown): string {
    const e = error as { response?: { status?: number, data?: unknown }, message?: string };
    const data = e?.response?.data;
    if (typeof data === 'string' && data.trim() !== '') {
        return data;
    }
    if (data && typeof data === 'object') {
        const body = data as { message?: unknown, error?: unknown };
        if (typeof body.message === 'string' && body.message.trim() !== '') {
            return body.message;
        }
        if (typeof body.error === 'string' && body.error.trim() !== '') {
            return `${e.response?.status ?? ''} ${body.error}`.trim();
        }
    }
    return e?.message ?? String(error);
}

/** An empty spec as starting point of a new draft. */
export function emptyAutonomyPolicySpec(): AutonomyPolicySpec {
    return {
        name: '',
        description: '',
        scope: {resourceIds: [], serviceInstanceIds: [], serviceOfferingIds: []},
        envelope: {
            maxRiskClass: 0,
            allowedChanges: [],
            rateLimit: {maxChanges: 10, window: 'P1D'},
            requiredEvidence: [],
            allowStacking: false,
        },
        review: {window: 'P30D', onOverdue: 'LOWER_TO_PROPOSE_ONLY', notifyUserIds: []},
    };
}

export interface AutonomyPoliciesStoreState {
    apiState: number,
    policies: AutonomyPolicy[],
    levels: Record<string, AutonomyLevelState>,
    /** Global level, upper bound for every policy; PROPOSE_ONLY is the global kill switch. */
    globalLevel: AutonomyLevelState | null,
}

export const useAutonomyPoliciesStore = defineStore('autonomyPoliciesStore', {
    state: (): AutonomyPoliciesStoreState => ({
        apiState: ApiState.INIT,
        policies: [],
        levels: {},
        globalLevel: null,
    }),

    getters: {
        levelOf: (state) => (policyId: string | undefined): AutonomyLevelState | undefined =>
            policyId ? state.levels[policyId] : undefined,
    },

    actions: {
        async loadPolicies() {
            this.apiState = this.apiState === ApiState.INIT ? ApiState.LOADING : ApiState.UPDATING;
            try {
                const api = ServiceManagementClient.autonomyPoliciesApi;
                const policies = (await api.getAutonomyPolicies()).data ?? [];
                const levels: Record<string, AutonomyLevelState> = {};
                await Promise.all(policies.filter(p => p.policyId).map(async policy => {
                    try {
                        levels[policy.policyId!] = (await api.getAutonomyLevel(policy.policyId!)).data;
                    } catch (e) {
                        logRequestError(e);
                    }
                }));
                try {
                    this.globalLevel = (await api.getGlobalAutonomyLevel()).data;
                } catch (e) {
                    logRequestError(e);
                }
                this.policies = policies;
                this.levels = levels;
                this.apiState = ApiState.LOADED;
            } catch (e) {
                logRequestError(e);
                this.apiState = ApiState.ERROR;
            }
        },

        async createPolicy(spec: AutonomyPolicySpec): Promise<AutonomyPolicy> {
            const policy = (await ServiceManagementClient.autonomyPoliciesApi.createAutonomyPolicy(spec)).data;
            await this.loadPolicies();
            return policy;
        },

        async updateDraft(policyId: string, spec: AutonomyPolicySpec): Promise<AutonomyPolicy> {
            const policy = (await ServiceManagementClient.autonomyPoliciesApi.updateAutonomyPolicyDraft(policyId, spec)).data;
            await this.loadPolicies();
            return policy;
        },

        /** contentHash: hash of the version the approver reviewed; the backend refuses if the draft changed since. */
        async approve(policyId: string, version: number, contentHash: string): Promise<AutonomyPolicy> {
            const policy = (await ServiceManagementClient.autonomyPoliciesApi.approveAutonomyPolicyVersion(policyId, version, contentHash)).data;
            await this.loadPolicies();
            return policy;
        },

        async revoke(policyId: string, reason?: string): Promise<AutonomyPolicy> {
            const policy = (await ServiceManagementClient.autonomyPoliciesApi.revokeAutonomyPolicy(policyId, reason || undefined)).data;
            await this.loadPolicies();
            return policy;
        },

        async setLevel(policyId: string, level: AutonomyLevel, reason?: string): Promise<AutonomyLevelState> {
            const state = (await ServiceManagementClient.autonomyPoliciesApi.setAutonomyLevel(policyId, {level, reason})).data;
            this.levels = {...this.levels, [policyId]: state};
            return state;
        },

        async setGlobalLevel(level: AutonomyLevel, reason?: string): Promise<AutonomyLevelState> {
            const state = (await ServiceManagementClient.autonomyPoliciesApi.setGlobalAutonomyLevel({level, reason})).data;
            this.globalLevel = state;
            return state;
        },

        async getVersions(policyId: string): Promise<AutonomyPolicy[]> {
            return (await ServiceManagementClient.autonomyPoliciesApi.getAutonomyPolicyVersions(policyId)).data ?? [];
        },

        async getAudit(policyId: string): Promise<AutonomyAuditEntry[]> {
            return (await ServiceManagementClient.autonomyPoliciesApi.getAutonomyPolicyAudit(policyId)).data ?? [];
        },

        async evaluate(proposal: ChangeProposal): Promise<AutonomyEvaluation> {
            return (await ServiceManagementClient.autonomyPoliciesApi.evaluateChangeProposal(proposal)).data;
        },
    },
});

/** Key of the firmware version of a device in the allowed changes; limited by the version jump. */
export const FIRMWARE_KEY = 'firmware';

export function isFirmwareChange(change: AllowedChange): boolean {
    return change.key?.trim() === FIRMWARE_KEY;
}

/** Fills the nested parts of an envelope that the form binds to. */
export function completeEnvelope(envelope: Envelope | undefined): Envelope {
    return {
        maxRiskClass: 0,
        allowStacking: false,
        ...envelope,
        rateLimit: {...envelope?.rateLimit},
        allowedActions: [...(envelope?.allowedActions ?? [])],
        allowedChanges: (envelope?.allowedChanges ?? []).map(change => ({...change, allowedValues: [...(change.allowedValues ?? [])]})),
        requiredEvidence: (envelope?.requiredEvidence ?? []).map(evidence => ({...evidence})),
    };
}

/** Deep copy of a spec with every part the edit form binds to. */
export function completeSpec(spec: AutonomyPolicySpec | undefined): AutonomyPolicySpec {
    const empty = emptyAutonomyPolicySpec();
    const source = spec ?? empty;
    return {
        ...source,
        name: source.name ?? '',
        description: source.description ?? '',
        scope: {
            resourceIds: [...(source.scope?.resourceIds ?? [])],
            serviceInstanceIds: [...(source.scope?.serviceInstanceIds ?? [])],
            serviceOfferingIds: [...(source.scope?.serviceOfferingIds ?? [])],
        },
        envelope: completeEnvelope(source.envelope),
        review: {...empty.review, ...source.review, notifyUserIds: [...(source.review?.notifyUserIds ?? [])]},
    };
}

function optionalNumber(value: unknown): number | undefined {
    if (value === '' || value === null || value === undefined) return undefined;
    const number = typeof value === 'number' ? value : Number(value);
    return Number.isNaN(number) ? undefined : number;
}

function optionalText(value: string | undefined | null): string | undefined {
    const trimmed = value?.trim();
    return trimmed ? trimmed : undefined;
}

function normalizeEnvelope(envelope: Envelope | undefined): Envelope | undefined {
    if (!envelope) return undefined;
    const rateLimit: RateLimit = {
        maxChanges: optionalNumber(envelope.rateLimit?.maxChanges),
        window: optionalText(envelope.rateLimit?.window),
    };
    return {
        ...envelope,
        maxRiskClass: optionalNumber(envelope.maxRiskClass),
        allowedActions: (envelope.allowedActions ?? []).length > 0 ? [...envelope.allowedActions!] : undefined,
        allowStacking: !!envelope.allowStacking,
        maxTargets: optionalNumber(envelope.maxTargets),
        rateLimit: rateLimit.maxChanges === undefined && rateLimit.window === undefined ? undefined : rateLimit,
        allowedChanges: (envelope.allowedChanges ?? []).map(change => {
            const allowedValues = (change.allowedValues ?? []).map(value => String(value).trim()).filter(value => value !== '');
            if (isFirmwareChange(change)) {
                return {
                    key: FIRMWARE_KEY,
                    maxVersionJump: change.maxVersionJump ?? undefined,
                    allowedValues: allowedValues.length > 0 ? allowedValues : undefined,
                };
            }
            return {
                key: change.key?.trim() ?? '',
                min: optionalNumber(change.min),
                max: optionalNumber(change.max),
                maxStep: optionalNumber(change.maxStep),
                allowedValues: allowedValues.length > 0 ? allowedValues : undefined,
            };
        }),
        requiredEvidence: (envelope.requiredEvidence ?? []).map(evidence => ({
            type: evidence.type?.trim() ?? '',
            status: evidence.status?.trim() ?? '',
            acceptRequesterEvidence: evidence.acceptRequesterEvidence ? true : undefined,
        })),
    };
}

/** The spec as sent to the backend: empty number fields are left out, texts are trimmed. Validation stays in the backend. */
export function normalizeSpec(spec: AutonomyPolicySpec): AutonomyPolicySpec {
    const review: Review | undefined = spec.review ? {
        window: optionalText(spec.review.window),
        onOverdue: spec.review.onOverdue,
        notifyUserIds: (spec.review.notifyUserIds ?? []).map(id => id.trim()).filter(id => id !== ''),
    } : undefined;
    return {
        name: spec.name?.trim() ?? '',
        description: optionalText(spec.description),
        scope: {
            resourceIds: [...(spec.scope?.resourceIds ?? [])],
            serviceInstanceIds: [...(spec.scope?.serviceInstanceIds ?? [])],
            // left out when empty, like the backend does for the content hash
            serviceOfferingIds: (spec.scope?.serviceOfferingIds ?? []).length > 0 ? [...spec.scope!.serviceOfferingIds!] : undefined,
        },
        envelope: normalizeEnvelope(spec.envelope),
        review,
    };
}

/** Number of resources, service instances and service offerings in the scope of a spec. */
export function scopeSize(spec: AutonomyPolicySpec | undefined): number {
    return (spec?.scope?.resourceIds?.length ?? 0) + (spec?.scope?.serviceInstanceIds?.length ?? 0)
        + (spec?.scope?.serviceOfferingIds?.length ?? 0);
}
