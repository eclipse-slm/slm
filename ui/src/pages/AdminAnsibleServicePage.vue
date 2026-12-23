<template>
  <admin-section
    name="ansible-service"
    :api-state="store.apiState"
    @retry="store.startPolling()"
  >
    <v-tabs
      v-model="tab"
      show-arrows
    >
      <v-tab
        v-for="key in ['jobs', 'operations', 'images']"
        :key="key"
        :value="key"
      >
        {{ t(`${prefix}.tabs.${key}`) }}
      </v-tab>
    </v-tabs>
    <ansible-admin-jobs
      v-if="tab === 'jobs'"
      @cancel-failed="onCancelFailed"
    />
    <ansible-admin-operations v-else-if="tab === 'operations'" />
    <ansible-admin-images v-else />
  </admin-section>

  <v-snackbar
    v-model="snackbar"
    :color="snackbarColor"
    :timeout="6000"
  >
    {{ snackbarText }}
  </v-snackbar>
</template>

<script setup lang="ts">
import {onBeforeUnmount, onMounted, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import AdminSection from "@/components/admin/AdminSection.vue";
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
