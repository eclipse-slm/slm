import { describe, expect, test } from 'vitest';
import { operatorWithoutEffect, roleConflict, roleDescription } from './userRoles';

describe('userRoles', () => {
  test('agents and devices exclude admins and approvers, in both directions', () => {
    expect(roleConflict('slm-agent', ['slm-admin'])).toContain('slm-admin');
    expect(roleConflict('slm-device', ['slm-approver'])).toContain('slm-approver');
    expect(roleConflict('slm-admin', ['slm-device'])).toContain('slm-device');
    expect(roleConflict('slm-approver', ['slm-agent'])).toContain('slm-agent');
  });

  test('other combinations are allowed', () => {
    expect(roleConflict('slm-operator', ['slm-agent', 'slm-admin'])).toBeUndefined();
    expect(roleConflict('slm-admin', ['slm-approver', 'slm-operator'])).toBeUndefined();
    expect(roleConflict('shift-lead', ['slm-agent'])).toBeUndefined();
  });

  test('the operator role has no effect for agents and devices', () => {
    expect(operatorWithoutEffect(['slm-operator', 'slm-agent'])).toBe(true);
    expect(operatorWithoutEffect(['slm-operator', 'slm-admin'])).toBe(false);
  });

  test('roles of the installation have a generic description', () => {
    expect(roleDescription('shift-lead')).toBe('Role of this installation');
  });
});
