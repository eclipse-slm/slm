<template>
  <base-material-card :title="$t('profile.account')">
    <dl class="profile-facts">
      <template
        v-for="{key, value} in facts"
        :key="key"
      >
        <dt>{{ $t(`profile.${key}`) }}</dt>
        <dd :class="{mono: key === 'userId'}">
          {{ value || '–' }}
        </dd>
      </template>
    </dl>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useUserStore} from '@/stores/userStore';

const userStore = useUserStore();

const facts = computed(() => {
  const info = (userStore.userInfo ?? {}) as {email?: string, given_name?: string, family_name?: string};
  return [
    {key: 'userName', value: userStore.userName},
    {key: 'firstName', value: info.given_name},
    {key: 'lastName', value: info.family_name},
    {key: 'email', value: info.email},
    {key: 'roles', value: userStore.userRoles?.filter((role: string) => role.startsWith('slm-')).join(', ')},
    {key: 'userId', value: userStore.userId},
  ];
});
</script>

<style scoped>
.profile-facts {
  display: grid;
  gap: 10px 16px;
  margin: 0;
  grid-template-columns: max-content minmax(0, 1fr);
}

.profile-facts dt { color: rgb(var(--v-theme-muted)); }
.profile-facts dd { margin: 0; overflow-wrap: anywhere; }
</style>
