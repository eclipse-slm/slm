<template>
  <v-main>
    <div
      ref="page"
      class="slm-page"
      :class="{'slm-page--tight': width > 0 && width < 800}"
    >
      <component
        :is="pageNotice"
        v-if="pageNotice"
      />
      <router-view />
    </div>
  </v-main>
  <resource-job-proposal />
</template>

<script setup lang="ts">
import {ref} from 'vue';
import {useElementSize} from '@vueuse/core';
import ResourceJobProposal from '@/components/production_windows/ResourceJobProposal.vue';
import pageNotice from '@/customization/pageNotice';

defineOptions({name: 'DashboardCoreView'});

// A side panel can leave less room than the width of the window tells
const page = ref<HTMLElement>();
const {width} = useElementSize(page);
</script>
