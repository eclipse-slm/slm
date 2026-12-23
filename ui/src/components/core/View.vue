<template>
  <v-main>
    <div class="slm-page">
      <router-view />
    </div>
  </v-main>
  <resource-job-proposal />
</template>

<script>
import ResourceJobProposal from '@/components/production_windows/ResourceJobProposal.vue';

export default {
  name: 'DashboardCoreView',
  components: {ResourceJobProposal},
}
</script>
