<script setup lang="ts">
import type {ServiceInstance} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import DependencyWarnings from "@/components/services/DependencyWarnings.vue";

withDefaults(defineProps<{
  service?: ServiceInstance | null;
  /** Readable name of the service and its device. */
  name?: string;
  show?: boolean;
  /** Dependent service instances the undeployment would break (messages of the dependency check). */
  dependencyWarnings?: string[];
}>(), {service: null, name: '', show: false, dependencyWarnings: () => []});

const emit = defineEmits<{ (e: 'confirmed'): void, (e: 'canceled'): void }>();
</script>

<template>
  <ConfirmDialog
    :show="show"
    :title="$t('services.delete.title')"
    :confirm-button-label="$t('services.delete.confirm')"
    :cancel-button-label="$t('services.cancel')"
    width="480"
    attention
    @confirmed="emit('confirmed')"
    @canceled="emit('canceled')"
  >
    <template #content>
      <p>{{ $t('services.delete.text', {name: name || service?.id}) }}</p>
      <p class="mono text-muted mt-1">
        {{ service?.id }}
      </p>
      <DependencyWarnings :warnings="dependencyWarnings" />
    </template>
  </ConfirmDialog>
</template>
