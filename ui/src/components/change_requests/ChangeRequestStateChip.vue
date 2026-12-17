<template>
  <v-chip
    :color="changeRequestStateColor(state)"
    size="small"
    variant="flat"
    :prepend-icon="changeRequestStateIcon(state)"
  >
    {{ state }}
  </v-chip>
</template>

<script setup lang="ts">
import {changeRequestStateColor, changeRequestStateIcon} from "@/utils/changeRequests";

defineProps<{ state?: string | null }>();
</script>
