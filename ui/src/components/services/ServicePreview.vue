<template>
  <PreviewPanel
    :label="$t('services.preview')"
    icon="mdi-apps"
    :title="row.name"
    :subtitle="row.version"
    :to="`/services/instances/${row.instance.id}`"
    :open-title="$t('services.open')"
    :previous-title="$t('services.previewPrevious')"
    :next-title="$t('services.previewNext')"
    :close-title="$t('services.previewClose')"
    :first="first"
    :last="last"
    @close="emit('close')"
    @step="by => emit('step', by)"
  >
    <div class="d-flex flex-wrap ga-2">
      <ServiceStatusChips :row="row" />
    </div>
    <ServiceFacts :instance="row.instance" />
  </PreviewPanel>
</template>

<script setup lang="ts">
import PreviewPanel from "@/components/base/PreviewPanel.vue";
import ServiceFacts from "@/components/services/ServiceFacts.vue";
import ServiceStatusChips from "@/components/services/ServiceStatusChips.vue";
import type {ServiceRow} from "@/components/services/serviceInstances";

defineProps<{row: ServiceRow, first?: boolean, last?: boolean}>();
const emit = defineEmits<{close: [], step: [by: number]}>();
</script>
