import { describe, expect, test } from 'vitest';
import { operatorWithoutEffect, roleConflicts, roleDescriptionKey } from './userRoles';

describe('userRoles', () => {
  test('agents and devices exclude admins and approvers, in both directions', () => {
    expect(roleConflicts('slm-agent', ['slm-admin'])).toContain('slm-admin');
    expect(roleConflicts('slm-device', ['slm-approver'])).toContain('slm-approver');
    expect(roleConflicts('slm-admin', ['slm-device'])).toContain('slm-device');
    expect(roleConflicts('slm-approver', ['slm-agent'])).toContain('slm-agent');
  });

  test('other combinations are allowed', () => {
    expect(roleConflicts('slm-operator', ['slm-agent', 'slm-admin'])).toEqual([]);
    expect(roleConflicts('slm-admin', ['slm-approver', 'slm-operator'])).toEqual([]);
    expect(roleConflicts('shift-lead', ['slm-agent'])).toEqual([]);
  });

  test('the operator role has no effect for agents and devices', () => {
    expect(operatorWithoutEffect(['slm-operator', 'slm-agent'])).toBe(true);
    expect(operatorWithoutEffect(['slm-operator', 'slm-admin'])).toBe(false);
  });

  test('roles of the installation have a generic description', () => {
    expect(roleDescriptionKey('shift-lead')).toBe('admin.role.other');
    expect(roleDescriptionKey('slm-agent')).toBe('admin.role.slm-agent');
  });
});
