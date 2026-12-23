import {describe, expect, it} from 'vitest';
import {durationText, policyRules, shortHash} from './autonomyPolicyFormat';

describe('durationText', () => {
    it('makes ISO durations readable', () => {
        expect(durationText('P30D')).toBe('30 days');
        expect(durationText('P1DT12H')).toBe('1 day 12 hours');
        expect(durationText('P2W')).toBe('2 weeks');
    });

    it('keeps what it does not understand', () => {
        expect(durationText('P1Y')).toBe('P1Y');
        expect(durationText(undefined)).toBe('');
    });
});

describe('policyRules', () => {
    it('describes an envelope', () => {
        expect(policyRules({
            envelope: {
                maxRiskClass: 1,
                allowedActions: ['UPDATE', 'ROLLOUT'],
                allowedChanges: [{key: 'version', allowedValues: ['2.0']}, {key: 'interval', min: 5, max: 60, maxStep: 10}],
                rateLimit: {maxChanges: 10, window: 'P1D'},
                maxTargets: 5,
                requiredEvidence: [{type: 'SCAN', status: 'PASSED'}],
            },
            review: {window: 'P30D'},
        })).toEqual([
            'Allowed actions: Update, Rollout.',
            'Up to risk class 1.',
            'version may change: only 2.0.',
            'interval may change: at least 5, at most 60, by at most 10 at a time.',
            'At most 10 automatic changes per device within 1 day.',
            'Rollouts with at most 5 targets.',
            'Evidence SCAN must have the state PASSED.',
            'The next change waits until a person has reviewed the last one.',
            'A person reviews each automatic change within 30 days.',
        ]);
    });

    it('names the defaults of an empty envelope', () => {
        expect(policyRules({envelope: {}})).toEqual([
            'Allowed actions: Update.',
            'Up to risk class 0.',
            'No setting is listed as allowed, so nothing is approved automatically.',
            'Rollouts are never approved automatically.',
            'The next change waits until a person has reviewed the last one.',
        ]);
        expect(policyRules(undefined)).toEqual([]);
    });
});

it('shortens hashes', () => {
    expect(shortHash('sha256:0123456789abcdef')).toBe('0123456789ab');
});
