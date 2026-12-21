import {beforeEach, describe, expect, it, vi} from 'vitest';
import {createPinia, setActivePinia} from 'pinia';

const keycloak = vi.hoisted(() => ({} as { tokenParsed?: { groups?: string[] } }));
vi.mock('@/app/appInstance', () => ({globals: {$keycloak: keycloak}}));

import {useUserStore} from './userStore';

describe('userStore.sharedUserGroups', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  it('keeps only the shared groups and sorts them', () => {
    keycloak.tokenParsed = {groups: ['/users/abc', '/userGroups/team-b', '/vendor/x', '/userGroups/team-a']};
    expect(useUserStore().sharedUserGroups).toEqual(['/userGroups/team-a', '/userGroups/team-b']);
  });

  it('is empty without groups in the token', () => {
    keycloak.tokenParsed = {};
    expect(useUserStore().sharedUserGroups).toEqual([]);
  });
});
