<script setup lang="ts">
import { ref, watch, computed, onMounted } from 'vue';
import { useI18n } from 'vue-i18n';
import {useToast} from "@/utils/toast";
import {CredentialDataType} from "@/api/platform-management/client";
import {debounce} from "chart.js/helpers";
import {CredentialFormData, KeyPairData, UsernamePasswordData} from "@/components/credentials/CredentialTypes";
import { useForm, useField } from 'vee-validate';
import PlatformManagementClient from '@/api/platform-management/platform-management-client'
import type { CredentialReadDTO } from '@/api/platform-management/client'
import CredentialDisplay from '@/components/credentials/CredentialDisplay.vue'

const $toast = useToast();
const {t} = useI18n();

const emit = defineEmits<{ (e: 'update:modelValue', value: CredentialFormData): void }>();
const props = defineProps({
  modelValue: { type: Object as () => CredentialFormData, required: false, default: undefined },
  allowExisting: { type: Boolean, default: false },
});

// vee-validate form + fields
const { validate } = useForm();

const credentialNameRule = (v: string | undefined) => {
  if (credentialDataTypeVal.value && credentialDataTypeVal.value !== USE_EXISTING_VALUE) {
    return v ? true : t('profile.credentials.form.nameRequired');
  }
  return true;
};
const { value: credentialNameVal, errorMessage: credentialNameError } = useField<string>('credentialName', credentialNameRule);

const USE_EXISTING_VALUE = 'USE_EXISTING';
type CredentialTypeOption = { title: string, value: string };
const { value: credentialDataTypeVal, errorMessage: credentialDataTypeError } = useField<string | undefined>('credentialDataType', (v: string | undefined) => v ? true : t('profile.credentials.form.typeRequired'));

const { value: usernameVal, errorMessage: usernameError } = useField<string>('username', (v: string | undefined) => {
  if (credentialDataTypeVal.value === CredentialDataType.UsernamePassword) return v ? true : t('profile.credentials.form.usernameRequired');
  return true;
});
const { value: passwordVal, errorMessage: passwordError } = useField<string>('password', (v: string | undefined) => {
  if (credentialDataTypeVal.value === CredentialDataType.UsernamePassword) return v ? true : t('profile.credentials.form.passwordRequired');
  return true;
});
const { value: publicKeyVal, errorMessage: publicKeyError } = useField<string>('publicKey', (v: string | undefined) => {
  if (credentialDataTypeVal.value === CredentialDataType.KeyPair) return v ? true : t('profile.credentials.form.publicKeyRequired');
  return true;
});
const { value: privateKeyVal, errorMessage: privateKeyError } = useField<string>('privateKey', (v: string | undefined) => {
  if (credentialDataTypeVal.value === CredentialDataType.KeyPair) return v ? true : t('profile.credentials.form.privateKeyRequired');
  return true;
});
const { value: existingCredentialIdVal, errorMessage: existingCredentialIdError } = useField<string>('existingCredentialId', (v: string | undefined) => {
  if (credentialDataTypeVal.value === USE_EXISTING_VALUE) return v ? true : t('profile.credentials.form.existingRequired');
  return true;
});

const credentialTypeOptions = computed(() => {
  const options: CredentialTypeOption[] = [
    {
      title: t('profile.credentials.types.USERNAME_PASSWORD'),
      value: CredentialDataType.UsernamePassword
    },
    {
      title: t('profile.credentials.types.KEY_PAIR'),
      value: CredentialDataType.KeyPair
    }
  ];
  if (props.allowExisting) {
    options.push({
      title: t('profile.credentials.form.useExisting'),
      value: USE_EXISTING_VALUE,
    });
  }
  return options;
});

const showPassword = ref(false);
const publicKeyFileName = ref<string | null>(null);
const privateKeyFileName = ref<string | null>(null);

const existingCredentials = ref<CredentialReadDTO[]>([])
const existingCredentialsLoading = ref(false);
const existingCredentialsError = ref<string | null>(null);

function usernameOf(credential: CredentialReadDTO): string | undefined {
  const data = credential.data;
  return data && 'username' in data ? data.username : undefined;
}

const existingCredentialOptions = computed(() => {
  return existingCredentials.value.map((credential) => {
    const type = credential.data?.credentialDataType;
    const username = usernameOf(credential);
    const name = credential.name;
    const typeLabel = type === CredentialDataType.UsernamePassword ? t('profile.credentials.types.USERNAME_PASSWORD') : t('profile.credentials.types.KEY_PAIR');
    const detail = username ? ` - ${username}` : '';
    return {
      title: `${name ? name + ' | ' : ''}${typeLabel}${detail} (${credential.id})`,
      value: credential.id,
    };
  });
});

const selectedExistingCredential = computed(() => {
  return existingCredentials.value.find((credential) => credential.id === existingCredentialIdVal.value) ?? null;
});

const emitDebounced = debounce(() => {
  // Silent: fields the user has not touched yet are not marked as wrong
  validate({mode: 'silent'}).then((validationResult) => {
      const formData = createFormData(validationResult.valid);
      emit('update:modelValue', formData);
  })
}, 300);

watch([
  credentialDataTypeVal, usernameVal, passwordVal, publicKeyVal, privateKeyVal, existingCredentialIdVal, credentialNameVal
], () => {
  emitDebounced();
});

onMounted(() => {
  if (props.allowExisting) {
    loadExistingCredentials();
  }
});

watch(credentialDataTypeVal, (value) => {
  if (
    value === USE_EXISTING_VALUE &&
    props.allowExisting &&
    existingCredentials.value.length === 0
  ) {
    loadExistingCredentials();
  }
  if (value !== USE_EXISTING_VALUE && existingCredentialIdVal.value) {
    existingCredentialIdVal.value = '';
  }
});

function clearPublicKeyFile() {
  publicKeyFileName.value = null;
  publicKeyVal.value = '';
}
function clearPrivateKeyFile() {
  privateKeyFileName.value = null;
  privateKeyVal.value = '';
}

function onPublicKeyFileChange(file: File | null) {
  if (!file) {
    publicKeyFileName.value = null;
    publicKeyVal.value = '';
    return;
  }
  publicKeyFileName.value = file.name;
  const reader = new FileReader();
  reader.onload = () => {
    publicKeyVal.value = String(reader.result ?? '');
  };
  reader.onerror = () => {
    $toast.error(t('profile.credentials.form.fileFailed'));
  };
  reader.readAsText(file);
}
function onPrivateKeyFileChange(file: File | null) {
  if (!file) {
    privateKeyFileName.value = null;
    privateKeyVal.value = '';
    return;
  }
  privateKeyFileName.value = file.name;
  const reader = new FileReader();
  reader.onload = () => {
    privateKeyVal.value = String(reader.result ?? '');
  };
  reader.onerror = () => {
    $toast.error(t('profile.credentials.form.fileFailed'));
  };
  reader.readAsText(file);
}

function onPublicKeyFileChangeWrapper(files: File | File[] | null) {
  const file: File | null = files && Array.isArray(files) ? files[0] ?? null : (files as File | null);
  onPublicKeyFileChange(file);
}
function onPrivateKeyFileChangeWrapper(files: File | File[] | null) {
  const file: File | null = files && Array.isArray(files) ? files[0] ?? null : (files as File | null);
  onPrivateKeyFileChange(file);
}

async function loadExistingCredentials() {
  if (existingCredentialsLoading.value) return;
  existingCredentialsLoading.value = true;
  existingCredentialsError.value = null;
  try {
    const response = await PlatformManagementClient.credentialsApi.getCredentialsOfUser();
    existingCredentials.value = response.data ?? [];
  } catch (err: unknown) {
    existingCredentialsError.value = (err instanceof Error ? err.message : undefined) ?? t('profile.credentials.loadFailed');
  } finally {
    existingCredentialsLoading.value = false;
  }
}

function clearForm() {
  credentialDataTypeVal.value = undefined;
  credentialNameVal.value = '';
  usernameVal.value = '';
  passwordVal.value = '';
  publicKeyVal.value = '';
  privateKeyVal.value = '';
  publicKeyFileName.value = null;
  privateKeyFileName.value = null;
  existingCredentialIdVal.value = '';
  existingCredentialsError.value = null;
}

defineExpose({ clearForm, createFormData });

function createFormData(isFormValid: boolean): CredentialFormData {
  const formData = {
    credentialName: credentialNameVal.value,
  } as CredentialFormData['formData'];

  if (credentialDataTypeVal.value === USE_EXISTING_VALUE) {
    formData.useExisting = true;
    formData.existingCredentialId = existingCredentialIdVal.value;
    formData.existingCredentialDataType = selectedExistingCredential.value?.data?.credentialDataType;
    return {
      isFormValid,
      formData
    };
  }

  if (credentialDataTypeVal.value === CredentialDataType.UsernamePassword) {
    formData.data = {
      credentialDataType: credentialDataTypeVal.value,
      username: usernameVal.value,
      password: passwordVal.value,
    } as UsernamePasswordData
  } else if (credentialDataTypeVal.value === CredentialDataType.KeyPair) {
    formData.data = {
      credentialDataType: credentialDataTypeVal.value,
      publicKey: publicKeyVal.value,
      privateKey: privateKeyVal.value,
    } as KeyPairData
  }

  return {
    isFormValid,
    formData
  };
}

// Vuetify custom-filter signature: (value, query, item); item.value is the credential id
function customCredentialFilter(_value: string, queryText: string, item?: { value: unknown }) {
  const lowerQuery = queryText.toLowerCase();
  const credential = existingCredentials.value.find(c => c.id === item?.value);
  if (!credential) return false;
  const name = credential.name?.toLowerCase() || '';
  const type = (credential.data?.credentialDataType || '').toLowerCase();
  const username = usernameOf(credential)?.toLowerCase() || '';
  const id = credential.id?.toLowerCase() || '';
  return (
    name.includes(lowerQuery) ||
    type.includes(lowerQuery) ||
    username.includes(lowerQuery) ||
    id.includes(lowerQuery)
  );
}
</script>

<template>
  <div>
    <!-- STEP 1: Credential Type -->
    <v-select
      v-model="credentialDataTypeVal"
      :items="credentialTypeOptions"
      item-title="title"
      item-value="value"
      :label="$t('profile.credentials.form.credentialType')"
      :placeholder="$t('profile.credentials.form.typePlaceholder')"
      density="comfortable"
      :error="!!credentialDataTypeError"
      :error-messages="credentialDataTypeError"
    />

    <v-text-field
      v-if="credentialDataTypeVal && credentialDataTypeVal !== USE_EXISTING_VALUE"
      v-model="credentialNameVal"
      :label="$t('profile.credentials.form.credentialName')"
      :error="!!credentialNameError"
      :error-messages="credentialNameError"
      class="mb-2"
    />

    <div v-if="credentialDataTypeVal === USE_EXISTING_VALUE && selectedExistingCredential">
      <div class="mb-2">
        <span class="text-body-small">{{ $t('profile.credentials.form.credentialName') }}:</span>
        <span class="font-weight-bold ml-1">{{ selectedExistingCredential.name ?? '-' }}</span>
      </div>
    </div>

    <div v-if="credentialDataTypeVal === USE_EXISTING_VALUE">
      <v-alert
        v-if="existingCredentialsError"
        type="error"
        variant="tonal"
        class="mb-2"
      >
        {{ existingCredentialsError }}
      </v-alert>

      <v-autocomplete
        v-model="existingCredentialIdVal"
        :items="existingCredentialOptions"
        item-title="title"
        item-value="value"
        :label="$t('profile.credentials.form.existing')"
        :placeholder="$t('profile.credentials.form.existingPlaceholder')"
        density="comfortable"
        :loading="existingCredentialsLoading"
        :error="!!existingCredentialIdError"
        :error-messages="existingCredentialIdError"
        :custom-filter="customCredentialFilter"
        clearable
      />

      <div
        v-if="selectedExistingCredential"
        class="mt-2"
      >
        <CredentialDisplay :credential="selectedExistingCredential" />
      </div>
    </div>

    <!-- STEP 2: Fields based on selected Credential Type -->
    <!-- STEP 2: Username/Password -->
    <div v-else-if="credentialDataTypeVal === CredentialDataType.UsernamePassword">
      <v-text-field
        v-model="usernameVal"
        :label="$t('profile.credentials.form.username')"
        :error="!!usernameError"
        :error-messages="usernameError"
      />
      <v-text-field
        v-model="passwordVal"
        :label="$t('profile.credentials.form.password')"
        :type="showPassword ? 'text' : 'password'"
        :append-inner-icon="showPassword ? 'mdi-eye' : 'mdi-eye-off'"
        :error="!!passwordError"
        :error-messages="passwordError"
        @click:append-inner="showPassword = !showPassword"
      />
    </div>

    <!-- STEP 2: Key Pair -->
    <div v-else-if="credentialDataTypeVal === CredentialDataType.KeyPair">
      <div class="mt-2 mb-2">
        <div class="text-label-large">
          {{ $t('profile.credentials.form.publicKey') }}
        </div>
        <div class="text-body-small">
          {{ $t('profile.credentials.form.publicKeyHint') }}
        </div>
      </div>
      <div>
        <v-file-input
          id="public-key-file-input"
          accept=".pem,.key,text/plain"
          density="compact"
          clearable
          @click:clear="clearPublicKeyFile"
          @update:model-value="onPublicKeyFileChangeWrapper"
        />
        <v-textarea
          v-model="publicKeyVal"
          auto-grow
          rows="1"
          max-rows="6"
          :error="!!publicKeyError"
          :error-messages="publicKeyError"
        />
      </div>

      <div class="mt-2 mb-2">
        <div class="text-label-large">
          {{ $t('profile.credentials.form.privateKey') }}
        </div>
        <div class="text-body-small">
          {{ $t('profile.credentials.form.privateKeyHint') }}
        </div>
      </div>
      <div>
        <v-file-input
          id="private-key-file-input"
          accept=".pem,.key,text/plain"
          density="compact"
          no-resize
          @click:clear="clearPrivateKeyFile"
          @update:model-value="onPrivateKeyFileChangeWrapper"
        />
        <v-textarea
          v-model="privateKeyVal"
          rows="6"
          no-resize
          :auto-grow="false"
          :error="!!privateKeyError"
          :error-messages="privateKeyError"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
</style>
