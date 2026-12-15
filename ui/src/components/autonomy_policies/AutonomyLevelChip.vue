<template>
  <v-chip
    :color="autonomyLevelColor(level)"
    :prepend-icon="icon"
    size="small"
    variant="flat"
  >
    {{ level ? t(`${prefix}.level.${level}`) : t(`${prefix}.level.unknown`) }}
  </v-chip>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyLevel} from "@/api/service-management/client";
import {autonomyLevelColor} from "@/stores/autonomyPoliciesStore";

const props = defineProps<{ level?: AutonomyLevel }>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';

const icon = computed(() => {
    switch (props.level) {
        case 'EXTENDED_ENVELOPE':
            return 'mdi-robot-excited-outline';
        case 'ENVELOPE':
            return 'mdi-robot-outline';
        default:
            return 'mdi-account-check-outline';
    }
});
</script>
