export const ROLE_ADMIN = 'slm-admin';
export const ROLE_APPROVER = 'slm-approver';
export const ROLE_OPERATOR = 'slm-operator';
export const ROLE_AGENT = 'slm-agent';
export const ROLE_DEVICE = 'slm-device';

const DESCRIPTIONS: Record<string, string> = {
  [ROLE_ADMIN]: 'Administrates the SLM: users, vendors, capabilities, change control and all objects',
  [ROLE_APPROVER]: 'Approves change requests (default approver role of the risk classes)',
  [ROLE_OPERATOR]: 'Starts jobs on devices, e.g. deploy, update, undeploy, install capabilities',
  [ROLE_AGENT]: 'AI agent or automation: proposes change requests, never starts jobs or approves',
  [ROLE_DEVICE]: 'Device or edge guard: reports audit events, never starts jobs or approves',
};

const RESTRICTED = [ROLE_AGENT, ROLE_DEVICE];
const PRIVILEGED = [ROLE_ADMIN, ROLE_APPROVER];

/** Roles without a description are roles of the installation, e.g. approver roles of risk classes. */
export function roleDescription(role: string): string {
  return DESCRIPTIONS[role] ?? 'Role of this installation';
}

/** Why the role cannot be selected with the other selected roles (same rule as in Platform Management). */
export function roleConflict(role: string, selected: string[]): string | undefined {
  const excluded = RESTRICTED.includes(role) ? PRIVILEGED : PRIVILEGED.includes(role) ? RESTRICTED : [];
  const conflicts = excluded.filter(other => selected.includes(other));
  return conflicts.length > 0 ? `Cannot be combined with ${conflicts.join(', ')}` : undefined;
}

/** Agents and devices never start jobs, so the operator role has no effect for them. */
export function operatorWithoutEffect(selected: string[]): boolean {
  return selected.includes(ROLE_OPERATOR) && RESTRICTED.some(role => selected.includes(role));
}
