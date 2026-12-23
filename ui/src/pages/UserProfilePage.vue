<template>
  <base-page-header
    :title="$t('profile.title')"
    :text="$t('profile.intro')"
  >
    <v-btn
      prepend-icon="mdi-logout"
      @click="globals.$keycloak.logoutFn()"
    >
      {{ $t('shell.logout') }}
    </v-btn>
  </base-page-header>

  <div
    id="user-profile"
    class="slm-two"
  >
    <user-credentials />

    <v-progress-linear
      v-if="loading"
      indeterminate
      color="secondary"
    />
    <v-alert
      v-else-if="failed"
      type="error"
    >
      {{ $t('profile.loadFailed') }}
    </v-alert>
    <user-profile-details v-else />
  </div>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import ApiState from '@/api/apiState';
import UserCredentials from '@/components/user/UserCredentials.vue';
import UserProfileDetails from '@/components/user/UserProfileDetails.vue';
import {globals} from '@/main';
import {useUserStore} from '@/stores/userStore';

const userStore = useUserStore();
const loading = computed(() => userStore.apiState === ApiState.LOADING || userStore.apiState === ApiState.INIT);
const failed = computed(() => userStore.apiState === ApiState.ERROR);

if (userStore.apiState === ApiState.INIT) {
  userStore.updateStore();
}
</script>
