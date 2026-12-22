<template>
  <span
    v-if="!resourceId || clusterName(resourceId)"
    class="text-no-wrap"
  >
    <v-icon
      v-if="resourceId"
      icon="mdi-server-network"
      size="small"
    />
    {{ targetName(resourceId) }}
  </span>
  <router-link
    v-else
    :to="`/resources/instances/${resourceId}`"
    class="target-label"
    :title="resourceId"
    @click.stop
  >
    {{ targetName(resourceId) }}
  </router-link>
</template>

<script setup lang="ts">
import {useTargetNames} from "@/components/services/useTargetNames";

/** Device (as link) or cluster a service runs on. */
defineProps<{ resourceId?: string | null }>();

const {targetName, clusterName} = useTargetNames();
</script>

<style scoped>
.target-label {
  text-decoration: none;
}

.target-label:hover {
  text-decoration: underline;
}
</style>
