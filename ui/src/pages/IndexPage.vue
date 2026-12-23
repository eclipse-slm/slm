<template>
  <v-app class="slm-app">
    <dashboard-core-drawer />
    <component
      :is="sidePanel"
      v-if="sidePanel"
    />
    <dashboard-core-app-bar />
    <dashboard-core-view />
    <dashboard-core-bottom-bar v-if="mobile" />
  </v-app>
</template>

<script setup>
import DashboardCoreAppBar from "@/components/core/AppBar.vue";
import DashboardCoreBottomBar from "@/components/core/BottomBar.vue";
import DashboardCoreDrawer from "@/components/core/Drawer.vue";
import DashboardCoreView from "@/components/core/View.vue";
import sidePanel from "@/customization/sidePanel";
import {useBreakpoints} from "@/app/useBreakpoints";
import {useThemePreference} from "@/utils/themePreference";

const {mobile} = useBreakpoints();
useThemePreference();
</script>

<style>
.slm-app { --slm-navigation: rgb(var(--v-theme-navigation)); }
</style>
