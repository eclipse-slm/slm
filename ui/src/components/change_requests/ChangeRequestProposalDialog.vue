<template>
  <ConfirmDialog
    :show="show"
    :title="t('changes.proposal.title')"
    :confirm-button-label="emergency ? t('changes.proposal.emergencyRun') : t('changes.command.submit')"
    :cancel-button-label="t('changes.cancel')"
    :confirm-button-disabled="!title.trim() || !justification.trim()"
    :confirm-loading="loading"
    width="560"
    @canceled="emit('canceled')"
    @confirmed="onConfirmed"
  >
    <template #content>
      <v-alert
        type="info"
        density="compact"
        class="mb-4"
      >
        {{ reason || t('changes.proposal.reason') }}
        {{ emergency ? t('changes.proposal.emergencyText') : t('changes.proposal.text') }}
      </v-alert>
      <v-text-field
        v-model="title"
        :label="t('changes.proposal.name')"
      />
      <v-textarea
        v-model="justification"
        :label="t('changes.proposal.justification')"
        rows="3"
        auto-grow
        autofocus
      />
      <v-select
        v-model="riskClass"
        :items="riskClassItems"
        :label="t('changes.proposal.riskClass')"
        :hint="t('changes.proposal.riskHint')"
        persistent-hint
        clearable
      />
      <v-checkbox
        v-if="isAdmin"
        v-model="emergency"
        :label="t('changes.proposal.emergency')"
        :hint="t('changes.proposal.emergencyHint')"
        persistent-hint
        color="error"
      />
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import {useToast} from "@/utils/toast";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequestCreateRequest} from "@/api/service-management/client";
import logRequestError from "@/api/restApiHelper";
import {requestErrorText} from "@/utils/bulkRun";
import {riskClassLabel} from "@/utils/changeRequests";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";

/*
 * Offered when deploy, update or undeploy is rejected because the target is under change control: submits the same
 * operation as a change request. The draft carries action and target; the person adds title and justification.
 * Administrators can run it as emergency change instead (the server refuses it to everyone else).
 */
const props = withDefaults(defineProps<{
  show: boolean,
  draft?: ChangeRequestCreateRequest | null,
  reason?: string | null,
}>(), {
  draft: null,
  reason: null,
});

const emit = defineEmits<{
  (e: 'canceled'): void,
  (e: 'submitted', changeRequestId: string): void,
}>();

const store = useChangeManagementStore();
const router = useRouter();
const {t} = useI18n();
const $toast = useToast();

const title = ref('');
const justification = ref('');
const riskClass = ref<number | null>(null);
const loading = ref(false);
const emergency = ref(false);

const isAdmin = computed(() => useUserStore().userRoles.includes('slm-admin'));

watch(() => props.show, (show) => {
  if (show) {
    title.value = props.draft?.title ?? '';
    justification.value = '';
    riskClass.value = null;
    emergency.value = false;
    store.load().catch(logRequestError);
  }
});

const riskClassItems = computed(() => store.riskClasses.map(rc => ({
  title: riskClassLabel(rc.level, store.riskClasses),
  value: rc.level,
})));

async function onConfirmed() {
  if (!props.draft) return;
  loading.value = true;
  try {
    const request: ChangeRequestCreateRequest = {
      ...props.draft,
      title: title.value.trim(),
      description: justification.value.trim(),
      submit: true,
    };
    if (riskClass.value !== null) {
      request.riskClass = riskClass.value;
    }
    const api = ServiceManagementClient.changeRequestsApi;
    const created = (await (emergency.value ? api.emergency(request) : api.createChangeRequest(request))).data;
    if (emergency.value && created.state === 'FAILED') {
      $toast.error(t('changes.proposal.emergencyFailed'));
    } else {
      $toast.info(t(emergency.value ? 'changes.proposal.emergencyRunning' : 'changes.done.submit'));
    }
    emit('submitted', created.id!);
    await router.push({path: `/change-requests/${created.id}`});
  } catch (e) {
    $toast.error(t('changes.proposal.failed', {reason: requestErrorText(e)}));
    logRequestError(e);
  } finally {
    loading.value = false;
  }
}
</script>
