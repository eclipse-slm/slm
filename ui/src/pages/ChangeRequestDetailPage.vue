<template>
  <change-request-detail :change-request-id="String(route.params.id)" />
</template>

<script setup lang="ts">
import {useRoute} from 'vue-router'
import ChangeRequestDetail from '@/components/change_requests/ChangeRequestDetail.vue'

const route = useRoute()
</script>
