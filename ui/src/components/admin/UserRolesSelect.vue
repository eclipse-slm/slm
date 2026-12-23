<script setup lang="ts">
import { useI18n } from 'vue-i18n';
import { operatorWithoutEffect, ROLE_ADMIN, roleConflicts, roleDescriptionKey } from '@/components/admin/userRoles';

const selected = defineModel<string[]>({ required: true });

const props = defineProps<{
  /** Roles that can be assigned */
  roles: string[];
  /** Administrators cannot revoke their own admin role */
  adminLocked?: boolean;
}>();

const { t } = useI18n();

const isLocked = (role: string) => Boolean(props.adminLocked) && role === ROLE_ADMIN;

function hint(role: string): string {
  const conflicts = roleConflicts(role, selected.value);
  return isLocked(role) ? t('admin.users.ownAdmin')
    : conflicts.length > 0 ? t('admin.users.conflict', { roles: conflicts.join(', ') })
      : t(roleDescriptionKey(role));
}
</script>

<template>
  <div>
    <v-checkbox
      v-for="role in roles"
      :key="role"
      v-model="selected"
      :value="role"
      :label="role"
      :disabled="isLocked(role) || (!selected.includes(role) && roleConflicts(role, selected).length > 0)"
      :hint="hint(role)"
      persistent-hint
      density="compact"
      :data-testid="`role-${role}`"
    />
    <v-alert
      v-if="operatorWithoutEffect(selected)"
      type="info"
      class="mt-4"
    >
      {{ $t('admin.users.operatorNoEffect') }}
    </v-alert>
  </div>
</template>
