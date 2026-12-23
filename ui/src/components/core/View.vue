<template>
  <div class="Site">
    <v-main class="Site-content">
      <router-view />
    </v-main>
    <dashboard-core-footer />
    <resource-job-proposal />
  </div>
</template>

<script>
import DashboardCoreFooter from "@/components/core/Footer.vue";
import ResourceJobProposal from "@/components/production_windows/ResourceJobProposal.vue";

export default {
    name: 'DashboardCoreView',

    components: {
      DashboardCoreFooter,
      ResourceJobProposal
    },
  }
</script>

<style scoped>
.Site {
  display: flex;
  min-height: 100vh;
  flex-direction: column;
}

.Site-content {
  flex: 1;
}
</style>
