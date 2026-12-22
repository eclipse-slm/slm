<script setup lang="ts">
import { operatorWithoutEffect, ROLE_ADMIN, roleConflict, roleDescription } from '@/components/admin/userRoles';

const selected = defineModel<string[]>({ required: true });

defineProps<{
  /** Roles that can be assigned */
  roles: string[];
  /** Administrators cannot revoke their own admin role */
  adminLocked?: boolean;
}>();
</script>

<template>
  <div>
    <v-checkbox
      v-for="role in roles"
      :key="role"
      v-model="selected"
      :value="role"
      :label="role"
      :disabled="(adminLocked && role === ROLE_ADMIN)
        || (!selected.includes(role) && roleConflict(role, selected) !== undefined)"
      :hint="adminLocked && role === ROLE_ADMIN
        ? 'Your own admin role can only be revoked by another administrator'
        : roleConflict(role, selected) ?? roleDescription(role)"
      persistent-hint
      density="compact"
      :data-testid="`role-${role}`"
    />
    <v-alert
      v-if="operatorWithoutEffect(selected)"
      type="info"
      variant="tonal"
      density="compact"
      class="mt-4"
    >
      Agents and devices never start jobs, slm-operator has no effect for this user.
    </v-alert>
  </div>
</template>
