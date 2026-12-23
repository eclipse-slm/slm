import type {AutonomyPolicySpec, AutonomyPolicyStatus} from "@/api/service-management/client";
import {i18n} from "@/utils/i18n";

/** First characters of a content hash (the full hash is shown as tooltip). */
export function shortHash(hash: string | undefined, length = 12): string {
    if (!hash) return '';
    const value = hash.includes(':') ? hash.substring(hash.indexOf(':') + 1) : hash;
    return value.substring(0, length);
}

export function policyStatusTone(status: AutonomyPolicyStatus | undefined): 'success' | 'info' | 'error' | 'neutral' {
    switch (status) {
        case 'APPROVED':
            return 'success';
        case 'DRAFT':
            return 'info';
        case 'REVOKED':
            return 'error';
        default:
            return 'neutral';
    }
}

/** "30 days" for P30D, "1 day 12 hours" for P1DT12H; anything else is returned as it is. */
export function durationText(duration: string | undefined): string {
    const parts = /^P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/.exec(duration ?? '');
    const text = ['week', 'day', 'hour', 'minute', 'second']
        .map((unit, index) => ({unit, n: Number(parts?.[index + 1] ?? 0)}))
        .filter(({n}) => n > 0)
        .map(({unit, n}) => i18n.t(`policies.duration.${unit}`, {n}, n))
        .join(' ');
    return text || (duration ?? '');
}

/**
 * The rules of a policy as sentences. They follow the evaluation of the backend: what is not listed as allowed is never
 * approved automatically.
 */
export function policyRules(spec: AutonomyPolicySpec | undefined): string[] {
    const envelope = spec?.envelope;
    if (!envelope) return [];
    const rule = (key: string, values: Record<string, unknown> = {}, n = 1) => i18n.t(`policies.rule.${key}`, values, n);
    const actions = envelope.allowedActions?.length ? envelope.allowedActions : ['UPDATE'];
    const changes = envelope.allowedChanges ?? [];
    const {maxChanges, window} = envelope.rateLimit ?? {};
    return [
        rule('actions', {actions: actions.map(action => i18n.t(`changes.action.${action.toUpperCase()}`)).join(', ')}),
        rule('risk', {level: envelope.maxRiskClass ?? 0}),
        ...(changes.length === 0 ? [rule('noChanges')] : changes.map(change => {
            const limits = [
                change.allowedValues?.length ? rule('values', {values: change.allowedValues.join(', ')}) : '',
                change.min != null ? rule('min', {value: change.min}) : '',
                change.max != null ? rule('max', {value: change.max}) : '',
                change.maxStep != null ? rule('step', {value: change.maxStep}) : '',
                change.maxVersionJump ? rule('versionJump', {jump: i18n.t(`policies.rule.jump.${change.maxVersionJump}`)}) : '',
            ].filter(Boolean);
            return rule('change', {key: change.key, limits: limits.join(', ') || rule('anyValue')});
        })),
        ...(maxChanges != null && window ? [rule('rate', {n: maxChanges, duration: durationText(window)}, maxChanges)] : []),
        envelope.maxTargets != null ? rule('targets', {n: envelope.maxTargets}, envelope.maxTargets) : rule('noTargets'),
        ...(envelope.requiredEvidence ?? []).map(evidence => rule(
            evidence.acceptRequesterEvidence ? 'evidenceTrusted' : 'evidence', {type: evidence.type, status: evidence.status})),
        rule(envelope.allowStacking ? 'stacking' : 'noStacking'),
        ...(spec.review?.window ? [rule('review', {duration: durationText(spec.review.window)})] : []),
    ];
}
