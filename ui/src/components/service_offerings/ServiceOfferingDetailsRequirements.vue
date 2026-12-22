<template>
  <base-empty-state
    v-if="requirements.length === 0"
    icon="mdi-check-circle-outline"
    :title="$t('catalog.requirements.none')"
    :text="$t('catalog.requirements.noneText')"
  />
  <base-material-card
    v-for="requirement in requirements"
    :key="requirement.id"
    :title="requirement.name"
  >
    <section
      v-for="(logic, index) in requirement.logics"
      :key="index"
      :class="{'mt-5': index > 0}"
    >
      <p class="text-muted">
        {{ $t(`catalog.requirements.${logic.type}`) }}
      </p>
      <div
        v-for="(property, propertyIndex) in logic.properties"
        :key="propertyIndex"
        class="slm-requirement"
      >
        <strong>{{ property.name }}</strong>
        <dl class="slm-facts mt-2">
          <dt>{{ $t('RequirementLabels.PropertyValue') }}</dt>
          <dd class="mono">
            {{ property.value }}
          </dd>
          <dt>{{ $t('RequirementLabels.PropertySemanticId') }}</dt>
          <dd class="mono">
            {{ property.semanticId }}
          </dd>
          <dt>{{ $t('RequirementLabels.ParentSubmodelsSemanticIds') }}</dt>
          <dd class="mono">
            {{ property.parentSubmodelsSemanticIds?.join(', ') }}
          </dd>
        </dl>
      </div>
    </section>
  </base-material-card>
</template>

<script setup lang="ts">
import {ref, watch} from 'vue';
import type {ServiceOfferingDTOApi, ServiceRequirement} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import logRequestError from '@/api/restApiHelper';

const props = defineProps<{
  serviceOffering: ServiceOfferingDTOApi;
  serviceOfferingVersionId?: string;
}>();

const requirements = ref<ServiceRequirement[]>([]);

watch(() => props.serviceOfferingVersionId, async versionId => {
  requirements.value = [];
  if (!versionId) {
    return;
  }
  try {
    const {data} = await ServiceManagementClient.serviceOfferingVersionsApi.getServiceOfferingVersionById(props.serviceOffering.id!, versionId);
    requirements.value = data.serviceRequirements ?? [];
  } catch (e) {
    logRequestError(e);
  }
}, {immediate: true});
</script>

<style lang="scss">
.slm-requirement {
  padding: 12px 14px;
  border: 1px solid rgb(var(--v-theme-line));
  border-radius: 10px;

  & + & { margin-top: 10px; }
}
</style>
