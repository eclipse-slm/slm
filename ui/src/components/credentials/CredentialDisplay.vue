<script setup lang="ts">
import RowWithLabel from "@/components/base/RowWithLabel.vue";
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import {CredentialDataType} from "@/api/platform-management/client";
import {useToast} from "@/utils/toast";
import {useClipboard} from "@vueuse/core";

const props = defineProps({
  credential: { type: Object, required: true },
  hideName: { type: Boolean, default: false },
})

const $toast = useToast();
const {t} = useI18n();
const { copy, isSupported } = useClipboard()

const credentialDataType = computed(() => props.credential?.data?.credentialDataType)

const copyToClipboard = (content) => {
  copy(content)
  $toast.info(t('profile.credentials.form.copied'))
}
</script>

<template>
  <div>
    <!-- CREDENTIAL NAME -->
    <RowWithLabel
      v-if="!props.hideName"
      :label="$t('profile.credentials.name')"
      :text="props.credential?.name ?? '-'"
    />
    <!-- USERNAME / PASSWORD -->
    <div v-if="credentialDataType === CredentialDataType.UsernamePassword">
      <RowWithLabel
        :label="$t('profile.credentials.form.username')"
        :text="props.credential?.data?.username"
        :copyable="true"
      />

      <RowWithLabel
        :label="$t('profile.credentials.form.password')"
        :divider="false"
      >
        <template #content>
          <v-tooltip>
            <template #activator="{ props: tp }">
              <span v-bind="tp">••••••••</span>
            </template>
            <span>{{ $t('profile.credentials.form.passwordSecret') }}</span>
          </v-tooltip>
        </template>
      </RowWithLabel>
    </div>

    <!-- KEY PAIR -->
    <div v-else-if="credentialDataType === CredentialDataType.KeyPair">
      <RowWithLabel :label="$t('profile.credentials.form.publicKey')">
        <template #content>
          <v-row>
            <v-col cols="11">
              <v-textarea
                readonly
                :model-value="credential?.data?.publicKey ?? ''"
                auto-grow
                rows="1"
                max-rows="6"
                variant="outlined"
                class="public-key-textarea"
              />
            </v-col>
            <v-col
              v-if="isSupported"
              cols="1"
            >
              <v-btn
                color="secondary"
                size="small"
                @click="copyToClipboard(props.credential?.data?.publicKey)"
              >
                <v-icon
                  icon="mdi-content-copy"
                />
              </v-btn>
            </v-col>
          </v-row>
        </template>
      </RowWithLabel>

      <RowWithLabel :label="$t('profile.credentials.form.privateKey')">
        <template #content>
          <v-tooltip>
            <template #activator="{ props: tp }">
              <span v-bind="tp">••••••••</span>
            </template>
            <span>{{ $t('profile.credentials.form.privateKeySecret') }}</span>
          </v-tooltip>
        </template>
      </RowWithLabel>
    </div>

    <div v-else>
      {{ $t('profile.credentials.form.unsupported', {type: credentialDataType}) }}
    </div>
  </div>
</template>

<style scoped>
.public-key-textarea textarea {
  max-height: 160px;
  overflow-y: auto;
}
</style>
