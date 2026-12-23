<script setup lang="ts">
import { watch, computed } from 'vue';
import { useI18n } from 'vue-i18n';
import { useForm, useField } from 'vee-validate';
import type { DeviceDetailsForm } from './DeviceDialogCreateTypes';
import { useResourceDevicesStore } from '@/stores/resourceDevicesStore';
import LocationSelect from '@/components/resources/LocationSelect.vue';

const emit = defineEmits<{ (e: 'update:modelValue', value: DeviceDetailsForm): void; }>();
const props = defineProps<{ modelValue: DeviceDetailsForm }>();

const resourceDevicesStore = useResourceDevicesStore();
const {t} = useI18n();
const locations = computed(() => resourceDevicesStore.locations);

// Validation rules
const hostnameRule = (v: string) => /^[A-Za-z0-9_-]+$/.test(v) || t('devices.form.hostnameInvalid');
const ipRule = (v: string) => /^\d{1,3}(?:\.\d{1,3}){3}$/.test(v) || t('devices.form.ipInvalid');

// vee-validate form
const { validate } = useForm({
  initialValues: props.modelValue?.formData || {
    hostname: '',
    ip: '',
    locationId: '',
    assetId: '',
    manufacturerName: '',
    product: '',
  },
});

const { value: hostname, errorMessage: hostnameError, meta: hostnameMeta, handleBlur: onHostnameBlur } = useField<string>('hostname', (v: string) => v ? hostnameRule(v) : t('devices.form.hostnameRequired'));
const { value: ip, errorMessage: ipError, meta: ipMeta, handleBlur: onIpBlur } = useField<string>('ip', (v: string) => v ? ipRule(v) : t('devices.form.ipRequired'));
const { value: locationId } = useField<string>('locationId');
const { value: assetId } = useField<string>('assetId');
const { value: manufacturerName } = useField<string>('manufacturerName');
const { value: product } = useField<string>('product');

// Sync incoming modelValue to fields
watch(() => props.modelValue, (val) => {
  if (val && val.formData) {
    hostname.value = val.formData.hostname || '';
    ip.value = val.formData.ip || '';
    locationId.value = val.formData.locationId || '';
    assetId.value = val.formData.assetId || '';
    manufacturerName.value = val.formData.manufacturerName || '';
    product.value = val.formData.product || '';
  }
}, { immediate: true });

// Emit changes to parent
watch([hostname, ip, locationId, assetId, manufacturerName, product], async () => {
  const form: DeviceDetailsForm = {
    isFormValid: false,
    formData: {
      hostname: hostname.value,
      ip: ip.value,
      locationId: locationId.value,
      assetId: assetId.value,
      manufacturerName: manufacturerName.value,
      product: product.value,
    }
  };
  const result = await validate();
  form.isFormValid = result.valid;
  emit('update:modelValue', form);
});
</script>

<template>
  <form @submit.prevent>
    <v-text-field
      v-model="hostname"
      :label="$t('devices.form.hostname')"
      required
      prepend-inner-icon="mdi-dns"
      :error-messages="hostnameMeta.touched ? hostnameError : undefined"
      @blur="onHostnameBlur"
    />
    <v-text-field
      v-model="ip"
      :label="$t('devices.form.ip')"
      required
      prepend-inner-icon="mdi-ip"
      :error-messages="ipMeta.touched ? ipError : undefined"
      @blur="onIpBlur"
    />
    <LocationSelect
      v-if="locations.length > 0"
      v-model="locationId"
    />
    <v-text-field
      v-model="assetId"
      :label="$t('devices.form.assetId')"
      prepend-inner-icon="mdi-barcode"
    />
    <v-text-field
      v-model="manufacturerName"
      :label="$t('devices.manufacturer')"
      prepend-inner-icon="mdi-factory"
    />
    <v-text-field
      v-model="product"
      :label="$t('devices.product')"
      prepend-inner-icon="mdi-cube"
    />
  </form>
</template>
