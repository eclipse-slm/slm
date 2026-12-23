<template>
  <v-table
    v-if="options.length > 0"
    class="slm-stack"
  >
    <thead>
      <tr>
        <th>{{ t('services.optionName') }}</th>
        <th>{{ t('services.optionValue') }}</th>
      </tr>
    </thead>
    <tbody>
      <tr
        v-for="option in options"
        :key="optionKey(option)"
      >
        <td>
          {{ option.name }}
          <div
            v-if="option.description"
            class="text-muted"
          >
            {{ option.description }}
          </div>
        </td>
        <td class="service-option-value">
          <span v-if="option.valueType === 'PASSWORD'">•••••••••••••</span>
          <template v-else-if="option.valueType === 'AAS_SM_TEMPLATE'">
            <a
              v-if="aasLinks[optionKey(option)]"
              :href="aasLinks[optionKey(option)].url"
              target="_blank"
              rel="noreferrer noopener"
            >
              {{ aasLinks[optionKey(option)].name }}
              <v-icon
                icon="mdi-open-in-new"
                size="small"
              />
            </a>
            <span v-else>{{ option.currentValue }}</span>
          </template>
          <a
            v-else-if="isLink(String(option.currentValue ?? ''))"
            :href="String(option.currentValue)"
            target="_blank"
            rel="noreferrer noopener"
          >{{ option.currentValue }}</a>
          <span v-else>{{ option.currentValue }}</span>
        </td>
      </tr>
    </tbody>
  </v-table>
  <p
    v-else
    class="text-muted"
  >
    {{ t('services.noOptions') }}
  </p>
</template>

<script setup lang="ts">
import {ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import logRequestError from "@/api/restApiHelper";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import type {ServiceOptionWithCurrentValue} from "@/api/service-management/client";
import {useEnvStore} from "@/stores/environmentStore";
import {encodeAasId} from "@/utils/aasId";
import {isLink} from "@/utils/changeRequests";

/** Options of a service with their values; an option for a submodel links to it. */
const props = defineProps<{ options: ServiceOptionWithCurrentValue[] }>();

const {t} = useI18n();
const envStore = useEnvStore();
const aasLinks = ref<Record<string, { name: string, url: string }>>({});

const optionKey = (option: ServiceOptionWithCurrentValue) => `${option.relation}|${option.key}`;

watch(() => props.options, options => {
  aasLinks.value = {};
  options.filter(option => option.valueType === 'AAS_SM_TEMPLATE').forEach(option => loadAasLink(option));
}, {immediate: true});

async function loadAasLink(option: ServiceOptionWithCurrentValue) {
  try {
    const [submodel] = (await ResourceManagementClient.submodelTemplatesRestControllerApi
      .getSubmodelTemplateInstancesBySemanticId(encodeAasId(option.defaultValue), String(option.currentValue))).data;
    if (submodel?.smEndpoint) {
      aasLinks.value[optionKey(option)] = {
        name: submodel.name ?? String(option.currentValue),
        url: `${envStore.basyxAasGuiUrl}/?aas=${submodel.smEndpoint.replace('aas/submodels', 'aas&path=submodels')}`,
      };
    }
  } catch (e) {
    logRequestError(e);
  }
}
</script>

<style scoped>
.service-option-value { overflow-wrap: anywhere; }
</style>
