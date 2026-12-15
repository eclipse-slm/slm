<template>
  <ConfirmDialog
    :show="show"
    :title="texts.title"
    :confirm-button-label="texts.confirm"
    cancel-button-label="Cancel"
    :attention="mode === 'reject'"
    :confirm-button-disabled="mode === 'reject' && !comment.trim()"
    :confirm-loading="loading"
    width="520"
    @canceled="emit('canceled')"
    @confirmed="onConfirmed"
  >
    <template #content>
      <div class="text-body-medium mb-4">
        {{ texts.text }}
        <strong>{{ changeRequest?.title }}</strong>
      </div>
      <v-textarea
        v-model="comment"
        :label="mode === 'reject' ? 'Reason (required)' : 'Comment (optional)'"
        rows="3"
        auto-grow
        variant="outlined"
        autofocus
      />
      <v-select
        v-if="mode === 'approve' && raiseTo.length > 0"
        v-model="raisedRiskClass"
        :items="raiseItems"
        label="Raise risk class (optional)"
        hint="Raising the class can require more approvals; it can only be raised"
        persistent-hint
        clearable
        variant="outlined"
      />
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import type {ChangeRequest, DecisionRequest, RiskClass} from "@/api/service-management/client";
import {riskClassLabel} from "@/utils/changeRequests";

export type DecisionMode = 'approve' | 'reject' | 'review';

const props = withDefaults(defineProps<{
  show: boolean,
  mode: DecisionMode,
  changeRequest?: ChangeRequest | null,
  raiseTo?: number[],
  riskClasses?: RiskClass[],
  loading?: boolean,
}>(), {
  changeRequest: null,
  raiseTo: () => [],
  riskClasses: () => [],
  loading: false,
});

const emit = defineEmits<{
  (e: 'canceled'): void,
  (e: 'confirmed', decision: DecisionRequest): void,
}>();

const comment = ref('');
const raisedRiskClass = ref<number | null>(null);

watch(() => props.show, (show) => {
  if (show) {
    comment.value = '';
    raisedRiskClass.value = null;
  }
});

const texts = computed(() => {
  switch (props.mode) {
    case 'reject': return {title: 'Reject change request', confirm: 'Reject', text: 'Reject'};
    case 'review': return {title: 'Confirm review', confirm: 'Confirm', text: 'Confirm the auto-approved change'};
    default: return {title: 'Approve change request', confirm: 'Approve', text: 'Approve'};
  }
});

const raiseItems = computed(() => props.raiseTo.map(level => ({
  title: riskClassLabel(level, props.riskClasses),
  value: level,
})));

function onConfirmed() {
  const decision: DecisionRequest = {comment: comment.value.trim() || undefined};
  if (props.mode === 'approve' && raisedRiskClass.value !== null) {
    decision.riskClass = raisedRiskClass.value;
  }
  emit('confirmed', decision);
}
</script>
