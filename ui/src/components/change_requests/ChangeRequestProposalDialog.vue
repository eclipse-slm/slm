<template>
  <ConfirmDialog
    :show="show"
    title="Submit as change request"
    confirm-button-label="Submit"
    cancel-button-label="Cancel"
    :confirm-button-disabled="!title.trim() || !justification.trim()"
    :confirm-loading="loading"
    width="560"
    @canceled="emit('canceled')"
    @confirmed="onConfirmed"
  >
    <template #content>
      <v-alert
        type="info"
        variant="tonal"
        density="compact"
        class="mb-4"
      >
        {{ reason || 'This target is under change control.' }}
        The change runs once the change request is approved.
      </v-alert>
      <v-text-field
        v-model="title"
        label="Title"
        variant="outlined"
      />
      <v-textarea
        v-model="justification"
        label="Justification (required)"
        rows="3"
        auto-grow
        variant="outlined"
        autofocus
      />
      <v-select
        v-model="riskClass"
        :items="riskClassItems"
        label="Risk class (optional)"
        hint="The server may raise it to the default class; it never lowers it"
        persistent-hint
        clearable
        variant="outlined"
      />
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useRouter} from "vue-router";
import {useToast} from "vue-toast-notification";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequestCreateRequest} from "@/api/service-management/client";
import logRequestError from "@/api/restApiHelper";
import {riskClassLabel} from "@/utils/changeRequests";
import {useChangeManagementStore} from "@/stores/changeManagementStore";

/*
 * Offered when deploy, update or undeploy is rejected because the target is under change control: submits the same
 * operation as a change request. The draft carries action and target; the person adds title and justification.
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
const $toast = useToast();

const title = ref('');
const justification = ref('');
const riskClass = ref<number | null>(null);
const loading = ref(false);

watch(() => props.show, (show) => {
  if (show) {
    title.value = props.draft?.title ?? '';
    justification.value = '';
    riskClass.value = null;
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
    const created = (await ServiceManagementClient.changeRequestsApi.createChangeRequest(request)).data;
    $toast.info('Change request submitted');
    emit('submitted', created.id!);
    await router.push({path: `/change-requests/${created.id}`});
  } catch (e) {
    $toast.error('Submitting the change request failed. See log for more information.');
    logRequestError(e);
  } finally {
    loading.value = false;
  }
}
</script>
