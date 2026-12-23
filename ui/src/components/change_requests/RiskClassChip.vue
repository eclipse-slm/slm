<template>
  <base-status-chip
    :tone="riskClassTone(level, riskClasses)"
    icon="mdi-shield-alert-outline"
    :text="riskClassLabel(level, riskClasses)"
    :title="description"
  />
</template>

<script setup lang="ts">
import {computed} from "vue";
import type {RiskClass} from "@/api/service-management/client";
import {riskClassTone, riskClassLabel} from "@/utils/changeRequests";

const props = withDefaults(defineProps<{ level?: number | null, riskClasses?: RiskClass[] }>(), {
  level: null,
  riskClasses: () => [],
});

const description = computed(() => props.riskClasses.find(rc => rc.level === props.level)?.description ?? '');
</script>
