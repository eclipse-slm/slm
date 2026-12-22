<template>
  <base-empty-state
    icon="mdi-map-marker-question-outline"
    :title="$t('profile.notFoundTitle')"
    :text="$t('profile.notFoundText')"
  >
    <v-btn
      color="primary"
      to="/dashboard"
    >
      {{ $t('profile.toDashboard') }}
    </v-btn>
  </base-empty-state>
</template>
