<template>
  <base-empty-state
    icon="mdi-lock-outline"
    :title="$t('profile.deniedTitle')"
    :text="$t('profile.deniedText')"
  >
    <v-btn
      color="primary"
      to="/dashboard"
    >
      {{ $t('profile.toDashboard') }}
    </v-btn>
  </base-empty-state>
</template>
