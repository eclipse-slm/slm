<template>
  <base-page-header
    :title="$t('about.title')"
    :text="$t('about.intro')"
  >
    <v-btn
      prepend-icon="mdi-content-copy"
      @click="copyDetails"
    >
      {{ $t('about.copy') }}
    </v-btn>
    <v-btn
      v-if="envStore.docsUrl"
      prepend-icon="mdi-book-open-variant-outline"
      :href="envStore.docsUrl"
      target="_blank"
      rel="noopener"
    >
      {{ $t('about.docs') }}
    </v-btn>
  </base-page-header>

  <section class="slm-about">
    <img
      src="../assets/img/fabos_logo_fabweiss.png"
      alt="FabOS"
    >
    <strong>{{ product.name }}</strong>
    <dl>
      <dt>{{ $t('about.version') }}</dt>
      <dd id="about-version">
        {{ envStore.appVersion || '–' }}
      </dd>
      <dt>{{ $t('about.variant') }}</dt>
      <dd id="about-variant">
        {{ product.variant }}
      </dd>
    </dl>
  </section>

  <versions-overview ref="versions" />

  <p class="text-muted">
    {{ $t('about.licence') }}
  </p>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import {useI18n} from 'vue-i18n';
import VersionsOverview from '@/components/admin/VersionsOverview.vue';
import product from '@/customization/product';
import {useEnvStore} from '@/stores/environmentStore';
import {useToast} from '@/utils/toast';

const {t} = useI18n();
const envStore = useEnvStore();
const $toast = useToast();
const versions = ref<InstanceType<typeof VersionsOverview> | null>(null);

async function copyDetails() {
  const lines = [
    `${product.name} ${envStore.appVersion} (${product.variant})`,
    ...(versions.value?.components ?? []).map(entry => `${entry.name}: ${entry.version ?? '-'} (${entry.status ?? '-'})`),
  ];
  try {
    await navigator.clipboard.writeText(lines.join('\n'));
    $toast.info(t('about.copied'));
  } catch (e) {
    console.debug(e);
  }
}
</script>

<style lang="scss">
.slm-about {
  display: grid;
  gap: 10px;
  padding: 26px 24px;
  border-radius: 14px;
  background: #004263;
  color: #fff;

  img { height: 30px; }
  strong { font-size: 26px; font-weight: 600; line-height: 1.2; }
  dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 18px; }
  dt { color: #a3c8da; }
  dd { font-weight: 500; }
}
</style>
