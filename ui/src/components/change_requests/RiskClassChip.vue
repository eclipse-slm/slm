<template>
  <v-chip
    :color="riskClassColor(level, riskClasses)"
    size="small"
    variant="tonal"
    prepend-icon="mdi-shield-alert-outline"
    :title="description"
  >
    {{ riskClassLabel(level, riskClasses) }}
  </v-chip>
</template>

<script setup lang="ts">
import {computed} from "vue";
import type {RiskClass} from "@/api/service-management/client";
import {riskClassColor, riskClassLabel} from "@/utils/changeRequests";

const props = withDefaults(defineProps<{ level?: number | null, riskClasses?: RiskClass[] }>(), {
  level: null,
  riskClasses: () => [],
});

const description = computed(() => props.riskClasses.find(rc => rc.level === props.level)?.description ?? '');
</script>
