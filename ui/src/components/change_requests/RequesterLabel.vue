<template>
  <span class="requester-label">
    <v-icon
      :icon="requesterIcon(requester?.type)"
      :color="requester?.type === 'AGENT' ? 'deep-purple' : undefined"
      size="small"
      :title="requester?.type"
      class="mr-1"
    />
    {{ requester?.name || requester?.subject || '–' }}
  </span>
</template>

<script setup lang="ts">
import type {Requester} from "@/api/service-management/client";
import {requesterIcon} from "@/utils/changeRequests";

defineProps<{ requester?: Requester | null }>();
</script>

<style scoped>
.requester-label {
  white-space: nowrap;
}
</style>
