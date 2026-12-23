<template>
  <v-container
    id="admin-ansible-service"
    fluid
    tag="section"
  >
    <div
      v-if="loading"
      class="text-center"
    >
      <v-progress-circular
        :size="70"
        :width="7"
        color="primary"
        indeterminate
      />
    </div>
    <div v-if="failed">
      Error
    </div>

    <base-material-card v-if="loaded">
      <template #heading>
        <overview-heading :text="t(`${prefix}.title`)" />
      </template>

      <v-tabs
        v-model="tab"
        color="primary"
      >
        <v-tab value="jobs">
          {{ t(`${prefix}.tabs.jobs`) }}
        </v-tab>
        <v-tab value="operations">
          {{ t(`${prefix}.tabs.operations`) }}
        </v-tab>
        <v-tab value="images">
          {{ t(`${prefix}.tabs.images`) }}
        </v-tab>
      </v-tabs>

      <v-window
        v-model="tab"
        class="mt-4"
      >
        <v-window-item value="jobs">
          <ansible-admin-jobs @cancel-failed="onCancelFailed" />
        </v-window-item>
        <v-window-item value="operations">
          <ansible-admin-operations />
        </v-window-item>
        <v-window-item value="images">
          <ansible-admin-images />
        </v-window-item>
      </v-window>
    </base-material-card>

    <v-snackbar
      v-model="snackbar"
      :color="snackbarColor"
      :timeout="6000"
    >
      {{ snackbarText }}
    </v-snackbar>
  </v-container>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import AnsibleAdminImages from "@/components/admin/ansible/AnsibleAdminImages.vue";
import AnsibleAdminJobs from "@/components/admin/ansible/AnsibleAdminJobs.vue";
import AnsibleAdminOperations from "@/components/admin/ansible/AnsibleAdminOperations.vue";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";

const {t} = useI18n();
const store = useAnsibleAdminStore();
const prefix = 'drawer.section.admin.ansible-service';

const tab = ref('jobs');
const snackbar = ref(false);
const snackbarText = ref('');
const snackbarColor = ref('info');

const loaded = computed(() => store.apiState === ApiState.LOADED || store.apiState === ApiState.UPDATING);
const loading = computed(() => store.apiState === ApiState.LOADING || store.apiState === ApiState.INIT);
const failed = computed(() => store.apiState === ApiState.ERROR);

function show(text: string, color: string) {
    snackbarText.value = text;
    snackbarColor.value = color;
    snackbar.value = true;
}

function onCancelFailed(id: string) {
    show(t(`${prefix}.jobs.cancelFailed`, {id: id.substring(0, 8)}), 'error');
}

watch(() => store.notice, (notice) => {
    if (!notice) return;
    const color = notice.kind === 'pull-success' ? 'success'
        : notice.kind === 'pull-started' ? 'info'
            : 'error';
    show(t(`${prefix}.images.notice.${notice.kind}`, {image: notice.image, detail: notice.detail ?? ''}), color);
});

onMounted(() => store.startPolling());
onBeforeUnmount(() => store.stopPolling());
</script>
