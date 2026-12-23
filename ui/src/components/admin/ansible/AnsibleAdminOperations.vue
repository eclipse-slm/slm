<template>
  <div
    id="ansible-admin-operations"
    class="slm-kpis"
  >
    <v-card
      v-for="card in statCards"
      :key="card.key"
      class="pa-4"
    >
      <div class="text-muted">
        {{ card.title }}
      </div>
      <div
        class="text-headline-large"
        :class="card.tone"
      >
        {{ card.value }}
      </div>
    </v-card>
  </div>

  <div class="slm-two">
    <base-material-card :title="t(`${prefix}.config.title`)">
      <dl class="ansible-config">
        <template
          v-for="entry in configEntries"
          :key="entry.key"
        >
          <dt>{{ entry.title }}</dt>
          <dd class="mono">
            {{ entry.value || '–' }}
          </dd>
        </template>
      </dl>
    </base-material-card>
    <base-material-card :title="t(`${prefix}.links.title`)">
      <v-list class="pa-0">
        <v-list-item
          href="/ansible-service/swagger-ui/index.html"
          target="_blank"
          rel="noopener"
          prepend-icon="mdi-api"
          :title="t(`${prefix}.links.swagger`)"
        />
        <v-list-item
          href="/ansible-service/v3/api-docs"
          target="_blank"
          rel="noopener"
          prepend-icon="mdi-code-json"
          :title="t(`${prefix}.links.openapi`)"
        />
      </v-list>
    </base-material-card>
  </div>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import {JOB_STATUSES} from "@/utils/jobStatus";

const {t} = useI18n();
const store = useAnsibleAdminStore();
const prefix = 'drawer.section.admin.ansible-service.operations';

const config = computed(() => store.status?.config);

const statCards = computed(() => {
    const status = store.status;
    const counts = status?.jobCounts ?? {};
    const num = (n?: number) => n ?? 0;
    return [
        {key: 'running', title: t(`${prefix}.running`), value: num(status?.runningJobs), tone: num(status?.runningJobs) > 0 ? 'text-secondary' : ''},
        {key: 'queued', title: t(`${prefix}.queued`), value: num(status?.queuedJobs), tone: num(status?.queuedJobs) > 0 ? 'text-warning' : ''},
        {key: 'failed24h', title: t(`${prefix}.failed24h`), value: num(status?.failedLast24h), tone: num(status?.failedLast24h) > 0 ? 'text-error' : ''},
        ...JOB_STATUSES.map(s => ({
            key: s,
            title: t(`jobs.status.${s}`),
            value: num((counts as Record<string, number>)[s]),
            tone: '',
        })),
    ];
});

const configEntries = computed(() => {
    const c = config.value;
    if (!c) return [];
    const row = (key: string, value: unknown) => ({
        key,
        title: t(`${prefix}.config.${key}`),
        value: Array.isArray(value) ? value.join(', ') : String(value ?? ''),
    });
    return [
        row('playbookContract', store.status?.playbookContract),
        row('defaultImage', c.defaultImage),
        row('allowedImagePrefixes', c.allowedImagePrefixes),
        row('parallelism', c.parallelism),
        row('maxQueued', c.maxQueued),
        row('defaultTimeoutMinutes', c.defaultTimeoutMinutes),
        row('maxTimeoutMinutes', c.maxTimeoutMinutes),
        row('maxCpus', c.maxCpus),
        row('maxMemoryMb', c.maxMemoryMb),
    ];
});
</script>

<style scoped>
.ansible-config {
  display: grid;
  gap: 10px 16px;
  margin: 0;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.ansible-config dt { color: rgb(var(--v-theme-muted)); }
.ansible-config dd { margin: 0; overflow-wrap: anywhere; }
</style>
