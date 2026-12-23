<template>
  <ConfirmDialog
    :show="rollout !== null"
    attention
    width="460"
    :title="$t('rollouts.cancelTitle')"
    :text="$t('rollouts.cancelText')"
    :confirm-button-label="$t('ServiceRollouts.actions.cancel')"
    :cancel-button-label="$t('rollouts.keep')"
    @canceled="emit('canceled')"
    @confirmed="emit('confirmed')"
  />
</template>

<script setup lang="ts">
import type {ServiceRollout} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

defineProps<{ rollout: ServiceRollout | null }>();
const emit = defineEmits<{ (e: 'canceled'): void, (e: 'confirmed'): void }>();
</script>
