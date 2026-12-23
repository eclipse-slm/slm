<template>
  <div id="ansible-admin-operations">
    <v-row>
      <v-col
        v-for="card in statCards"
        :key="card.key"
        cols="6"
        md="3"
      >
        <v-card
          :color="card.highlight ? card.color : undefined"
          :variant="card.highlight ? 'tonal' : 'outlined'"
        >
          <v-card-text>
            <div class="text-body-small">
              {{ card.title }}
            </div>
            <div class="text-headline-large">
              {{ card.value }}
            </div>
          </v-card-text>
        </v-card>
      </v-col>
    </v-row>

    <v-row>
      <v-col
        cols="12"
        md="8"
      >
        <v-card variant="outlined">
          <v-card-title>{{ t('drawer.section.admin.ansible-service.operations.config.title') }}</v-card-title>
          <v-list
            v-if="config"
            density="compact"
          >
            <v-list-item
              v-for="entry in configEntries"
              :key="entry.key"
              :title="entry.title"
              :subtitle="entry.value"
            />
          </v-list>
        </v-card>
      </v-col>
      <v-col
        cols="12"
        md="4"
      >
        <v-card variant="outlined">
          <v-card-title>{{ t('drawer.section.admin.ansible-service.operations.links.title') }}</v-card-title>
          <v-list density="compact">
            <v-list-item
              href="/ansible-service/swagger-ui/index.html"
              target="_blank"
              rel="noopener"
              prepend-icon="mdi-api"
              :title="t('drawer.section.admin.ansible-service.operations.links.swagger')"
            />
            <v-list-item
              href="/ansible-service/v3/api-docs"
              target="_blank"
              rel="noopener"
              prepend-icon="mdi-code-json"
              :title="t('drawer.section.admin.ansible-service.operations.links.openapi')"
            />
          </v-list>
        </v-card>
      </v-col>
    </v-row>
  </div>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import {JOB_STATUSES, jobStatusLabel} from "@/utils/jobStatus";

const {t} = useI18n();
const store = useAnsibleAdminStore();
const prefix = 'drawer.section.admin.ansible-service.operations';

const config = computed(() => store.status?.config);

const statCards = computed(() => {
    const status = store.status;
    const counts = status?.jobCounts ?? {};
    const num = (n?: number) => n ?? 0;
    return [
        {key: 'running', title: t(`${prefix}.running`), value: num(status?.runningJobs), highlight: num(status?.runningJobs) > 0, color: 'primary'},
        {key: 'queued', title: t(`${prefix}.queued`), value: num(status?.queuedJobs), highlight: num(status?.queuedJobs) > 0, color: 'warning'},
        {key: 'failed24h', title: t(`${prefix}.failed24h`), value: num(status?.failedLast24h), highlight: num(status?.failedLast24h) > 0, color: 'error'},
        ...JOB_STATUSES.map(s => ({
            key: s,
            title: jobStatusLabel(s),
            value: num((counts as Record<string, number>)[s]),
            highlight: false,
            color: 'primary',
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
