<template>
  <span class="service-ports">
    <a
      v-for="port in portLinks(instance, targetIp(instance.resourceId))"
      :key="port.text"
      class="mono"
      :href="port.link"
      target="_blank"
      rel="noreferrer noopener"
      :title="port.link"
      @click.stop
    >{{ port.text }}</a>
  </span>
</template>

<script setup lang="ts">
import type {ServiceInstance} from "@/api/service-management/client";
import {portLinks} from "@/components/services/serviceInstances";
import {useTargetNames} from "@/components/services/useTargetNames";

/** Links to the published ports of a service. */
defineProps<{ instance: ServiceInstance }>();

const {targetIp} = useTargetNames();
</script>

<style scoped>
.service-ports {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 2px 10px;
}
</style>
