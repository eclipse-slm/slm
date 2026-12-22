<script setup lang="ts">
import { computed } from 'vue';
import { useI18n } from 'vue-i18n';
import { useUserStore } from '@/stores/userStore';

/**
 * Selects the owner group of a new object: the personal group of the user or one of the shared
 * groups (/userGroups/<name>) the user is a member of. Hidden while the user has no shared group,
 * so the dialogs stay unchanged for users without teams.
 */
const model = defineModel<string | undefined>({ default: undefined });

const userStore = useUserStore();
const {t} = useI18n();

// undefined means the personal group, so callers can use `owner ?? userStore.fullPathUserGroupId`
const selected = computed({
  get: () => model.value ?? userStore.fullPathUserGroupId,
  set: (value) => { model.value = value; },
});

const SHARED_PREFIX = '/userGroups/';

const items = computed(() => [
  { title: t('profile.owner.personal'), value: userStore.fullPathUserGroupId },
  ...userStore.sharedUserGroups.map(path => ({
    title: path.substring(SHARED_PREFIX.length),
    subtitle: path,
    value: path,
  })),
]);

const visible = computed(() => userStore.sharedUserGroups.length > 0);
</script>

<template>
  <v-select
    v-if="visible"
    v-model="selected"
    :items="items"
    item-title="title"
    item-value="value"
    :label="$t('profile.owner.title')"
    :hint="$t('profile.owner.hint')"
    persistent-hint
    class="mb-4"
    data-testid="owner-group-select"
  />
</template>
