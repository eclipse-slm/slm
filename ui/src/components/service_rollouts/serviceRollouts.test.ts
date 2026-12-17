import {describe, expect, it} from 'vitest';
import {
  commonServiceOfferingId,
  isRolloutInProgress,
  modeNeedsTargetVersion,
  rolloutProgress,
  rolloutStateColor
} from './serviceRollouts';

const rollout = (state: string, targetStates: string[]) => ({
  state,
  targets: targetStates.map(s => ({state: s})),
}) as never;

describe('serviceRollouts', () => {
  it('counts targets per state', () => {
    expect(rolloutProgress(rollout('RUNNING', ['SUCCEEDED', 'FAILED', 'SKIPPED', 'RUNNING', 'WAITING', 'PENDING', 'PENDING'])))
      .toEqual({total: 7, done: 3, succeeded: 1, failed: 1, skipped: 1, running: 1, waiting: 1, pending: 2});
    expect(rolloutProgress(null).total).toBe(0);
  });

  it('knows whether a rollout still changes something', () => {
    expect(isRolloutInProgress(rollout('PAUSED', ['PENDING']))).toBe(true);
    expect(isRolloutInProgress(rollout('CANCELLED', ['RUNNING', 'SKIPPED']))).toBe(true);
    expect(isRolloutInProgress(rollout('CANCELLED', ['WAITING', 'SKIPPED']))).toBe(true);
    expect(isRolloutInProgress(rollout('CANCELLED', ['SUCCEEDED', 'SKIPPED']))).toBe(false);
    expect(isRolloutInProgress(rollout('COMPLETED', ['SUCCEEDED']))).toBe(false);
    expect(isRolloutInProgress(rollout('PENDING_APPROVAL', ['PENDING']))).toBe(true);
  });

  it('finds the common offering of selected instances', () => {
    expect(commonServiceOfferingId([{serviceOfferingId: 'a'}, {serviceOfferingId: 'a'}])).toBe('a');
    expect(commonServiceOfferingId([{serviceOfferingId: 'a'}, {serviceOfferingId: 'b'}])).toBeUndefined();
    expect(commonServiceOfferingId([])).toBeUndefined();
  });

  it('maps states and modes', () => {
    expect(rolloutStateColor('FAILED')).toBe('error');
    expect(rolloutStateColor('SUCCEEDED')).toBe('success');
    expect(rolloutStateColor('PENDING')).toBe('grey');
    expect(rolloutStateColor('PENDING_APPROVAL')).toBe('secondary');
    expect(rolloutStateColor('WAITING')).toBe('secondary');
    expect(modeNeedsTargetVersion('ROLLBACK_TO_PREVIOUS')).toBe(false);
    expect(modeNeedsTargetVersion('UPDATE_TO_VERSION')).toBe(true);
  });
});
