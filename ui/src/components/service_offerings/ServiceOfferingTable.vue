<template>
  <p
    v-if="serviceOfferings.length === 0"
    class="text-muted mb-0"
  >
    {{ $t('catalog.vendors.noOfferings') }}
  </p>
  <v-data-table
    v-else
    v-model:expanded="expanded"
    class="slm-stack"
    :headers="headers"
    :items="serviceOfferings"
    :hide-default-footer="serviceOfferings.length <= 10"
  >
    <template #item="{ item, internalItem, isExpanded, toggleExpand }">
      <tr
        class="cursor-pointer"
        @click="toggleExpand(internalItem)"
      >
        <td><strong>{{ item.name }}</strong></td>
        <td :data-label="$t('catalog.category')">
          {{ store.serviceOfferingCategoryNameById(item.serviceCategoryId) }}
        </td>
        <td :data-label="$t('catalog.source')">
          <v-icon
            :icon="item.scmBased ? 'mdi-git' : 'mdi-account-outline'"
            size="18"
            class="mr-1 text-muted"
          />
          {{ $t(item.scmBased ? 'catalog.sourceGit' : 'catalog.sourceManual') }}
        </td>
        <td>
          <div class="d-flex justify-end">
            <v-btn
              icon="mdi-plus"
              variant="text"
              size="small"
              :disabled="item.scmBased"
              :title="$t('catalog.vendors.addVersion')"
              @click.stop="router.push(versionPath(item))"
            />
            <v-btn
              id="editServiceOfferingButton"
              icon="mdi-pencil-outline"
              variant="text"
              size="small"
              :disabled="item.scmBased"
              :title="$t('buttons.Edit')"
              @click.stop="router.push(`/services/vendors/${item.serviceVendorId}/offerings/${item.id}`)"
            />
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              size="small"
              :title="$t('catalog.delete')"
              @click.stop="$emit('service-offering-delete', item)"
            />
            <v-btn
              :icon="isExpanded(internalItem) ? 'mdi-chevron-up' : 'mdi-chevron-down'"
              variant="text"
              size="small"
              :title="$t('catalog.vendors.versions')"
              :aria-expanded="isExpanded(internalItem)"
              @click.stop="toggleExpand(internalItem)"
            />
          </div>
        </td>
      </tr>
    </template>

    <template #expanded-row="{ columns, item: offering }">
      <tr class="slm-versions">
        <td :colspan="columns.length">
          <p
            v-if="offering.scmBased"
            class="text-muted my-3"
          >
            {{ $t('catalog.vendors.gitHint') }}
          </p>
          <v-table v-if="versionsOf(offering)?.length">
            <tbody>
              <tr
                v-for="version in versionsOf(offering)"
                :key="version.id"
              >
                <td class="mono">
                  {{ version.version }}
                </td>
                <td class="text-muted">
                  {{ formatJobDate(version.created, false) }}
                </td>
                <td class="text-right">
                  <v-btn
                    icon="mdi-pencil-outline"
                    variant="text"
                    size="small"
                    :disabled="offering.scmBased"
                    :title="$t('buttons.Edit')"
                    @click="router.push(versionPath(offering, version.id))"
                  />
                  <v-btn
                    icon="mdi-delete-outline"
                    variant="text"
                    size="small"
                    :disabled="offering.scmBased"
                    :title="$t('catalog.delete')"
                    @click="$emit('service-offering-version-delete', {...version, serviceOfferingId: offering.id})"
                  />
                </td>
              </tr>
            </tbody>
          </v-table>
          <div
            v-else-if="versionsOf(offering)"
            class="d-flex flex-wrap align-center ga-3 my-3"
          >
            <span class="text-muted">{{ $t('catalog.noVersion') }}</span>
            <v-btn
              v-if="!offering.scmBased"
              prepend-icon="mdi-plus"
              @click="router.push(versionPath(offering))"
            >
              {{ $t('catalog.vendors.firstVersion') }}
            </v-btn>
          </div>
          <v-progress-linear
            v-else
            indeterminate
            color="secondary"
          />
        </td>
      </tr>
    </template>
  </v-data-table>
</template>

<script setup lang="ts">
/** Offerings of a vendor with their versions. Offerings from a Git repository are changed there, not here. */
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useRouter} from 'vue-router';
import logRequestError from '@/api/restApiHelper';
import type {ServiceOfferingDTOApi} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import {versionsByDate} from '@/components/service_offerings/offerings';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {formatJobDate} from '@/utils/jobStatus';

interface Version { id: string, version: string, created?: string }

const props = withDefaults(defineProps<{serviceOfferings?: ServiceOfferingDTOApi[]}>(), {serviceOfferings: () => []});
defineEmits<{
  'service-offering-delete': [offering: ServiceOfferingDTOApi],
  'service-offering-version-delete': [version: Version & {serviceOfferingId: string}],
}>();

const {t} = useI18n();
const router = useRouter();
const store = useServiceOfferingsStore();
const expanded = ref<string[]>([]);
const versions = ref<Record<string, Version[]>>({});

const headers = computed(() => [
  {title: t('catalog.wizard.name'), value: 'name', sortable: true},
  {title: t('catalog.category'), value: 'serviceCategoryId', sortable: true},
  {title: t('catalog.source'), value: 'scmBased', sortable: true},
  {title: '', value: 'actions'},
]);

const versionsOf = (offering: ServiceOfferingDTOApi) => versions.value[offering.id!];
const versionPath = (offering: ServiceOfferingDTOApi, versionId = '') =>
  `/services/vendors/${offering.serviceVendorId}/offerings/${offering.id}/versions/${versionId}`;

async function loadVersions(offeringId: string) {
  try {
    const {data} = await ServiceManagementClient.serviceOfferingVersionsApi.getServiceOfferingVersionsOfServiceOffering(offeringId);
    versions.value[offeringId] = versionsByDate(data as Version[]);
  } catch (e) {
    versions.value[offeringId] ??= [];
    logRequestError(e);
  }
}

watch(expanded, ids => ids.filter(id => !versions.value[id]).forEach(loadVersions));

// The offerings are loaded again after a change
watch(() => props.serviceOfferings, () => {
  versions.value = {};
  updateExpanded();
});

/** Loads the versions of the open rows again, e.g. after one was deleted */
function updateExpanded() {
  expanded.value.forEach(loadVersions);
}

defineExpose({updateExpanded});
</script>

<style lang="scss">
.slm-versions > td { background: rgb(var(--v-theme-soft)); }
</style>
