export const ROLE_ADMIN = 'slm-admin';
export const ROLE_APPROVER = 'slm-approver';
export const ROLE_OPERATOR = 'slm-operator';
export const ROLE_AGENT = 'slm-agent';
export const ROLE_DEVICE = 'slm-device';

const RESTRICTED = [ROLE_AGENT, ROLE_DEVICE];
const PRIVILEGED = [ROLE_ADMIN, ROLE_APPROVER];

const DESCRIBED = [ROLE_ADMIN, ROLE_APPROVER, ROLE_OPERATOR, ROLE_AGENT, ROLE_DEVICE];

/** Key of the description; other roles are roles of the installation, e.g. approver roles of risk classes. */
export function roleDescriptionKey(role: string): string {
  return `admin.role.${DESCRIBED.includes(role) ? role : 'other'}`;
}

/** Selected roles the role cannot be combined with (same rule as in Platform Management). */
export function roleConflicts(role: string, selected: string[]): string[] {
  const excluded = RESTRICTED.includes(role) ? PRIVILEGED : PRIVILEGED.includes(role) ? RESTRICTED : [];
  return excluded.filter(other => selected.includes(other));
}

/** Agents and devices never start jobs, so the operator role has no effect for them. */
export function operatorWithoutEffect(selected: string[]): boolean {
  return selected.includes(ROLE_OPERATOR) && RESTRICTED.some(role => selected.includes(role));
}
