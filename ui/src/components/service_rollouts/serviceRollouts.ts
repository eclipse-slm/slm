import type {ServiceRollout, ServiceRolloutTarget} from "@/api/service-management/client";

/** Vuetify colour of a rollout state or a target state. */
export function rolloutStateColor(state?: string): string {
  switch (state) {
    case 'COMPLETED':
    case 'SUCCEEDED':
      return 'success';
    case 'FAILED':
      return 'error';
    case 'PAUSED':
      return 'warning';
    case 'PENDING_APPROVAL':
      return 'secondary';
    case 'RUNNING':
      return 'info';
    default:
      return 'grey';
  }
}

export interface RolloutProgress {
  total: number;
  done: number;
  succeeded: number;
  failed: number;
  skipped: number;
  running: number;
  pending: number;
}

/** Counts of the targets per state; done = succeeded + failed + skipped. */
export function rolloutProgress(rollout?: ServiceRollout | null): RolloutProgress {
  const targets: ServiceRolloutTarget[] = rollout?.targets ?? [];
  const count = (state: string) => targets.filter(t => t.state === state).length;
  const succeeded = count('SUCCEEDED');
  const failed = count('FAILED');
  const skipped = count('SKIPPED');
  return {
    total: targets.length,
    done: succeeded + failed + skipped,
    succeeded,
    failed,
    skipped,
    running: count('RUNNING'),
    pending: count('PENDING'),
  };
}

/** Not ended yet: waiting for the approval of its change request, pending, running or paused. */
export function isRolloutActive(rollout?: ServiceRollout | null): boolean {
  return rollout?.state === 'PENDING_APPROVAL' || rollout?.state === 'PENDING' || rollout?.state === 'RUNNING'
    || rollout?.state === 'PAUSED';
}

/** Whether a rollout still changes something: active, or cancelled with running targets. */
export function isRolloutInProgress(rollout?: ServiceRollout | null): boolean {
  return isRolloutActive(rollout) || (rollout?.state === 'CANCELLED' && rolloutProgress(rollout).running > 0);
}

/** The one service offering all given instances belong to; undefined if none or several. */
export function commonServiceOfferingId(instances: { serviceOfferingId?: string }[]): string | undefined {
  const ids = new Set(instances.map(i => i.serviceOfferingId));
  return ids.size === 1 ? [...ids][0] : undefined;
}

export function modeNeedsTargetVersion(mode?: string): boolean {
  return mode === 'UPDATE_TO_VERSION' || mode === 'ROLLBACK_TO_VERSION';
}
