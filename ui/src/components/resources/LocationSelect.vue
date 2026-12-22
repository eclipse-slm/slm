<template>
  <v-autocomplete
    v-model="model"
    :items="items"
    :label="label ?? $t('devices.location')"
    prepend-inner-icon="mdi-map-marker-outline"
    clearable
  />
</template>

<script setup lang="ts">
/** Choice of a location by its full path. `exclude` leaves out a location and everything below it. */
import {computed} from 'vue';
import {useLocations} from '@/components/resources/useLocations';
import {flatten, pathText} from '@/utils/locations';

const props = defineProps<{label?: string, exclude?: string}>();
const model = defineModel<string | null>({default: null});
const {nodes, byId} = useLocations();

const items = computed(() => {
  const excluded = props.exclude ? byId.value.get(props.exclude) : undefined;
  const hidden = new Set(excluded ? flatten([excluded]).map(({id}) => id) : []);
  return nodes.value.filter(({id}) => !hidden.has(id)).map(node => ({value: node.id, title: pathText(node)}));
});
</script>
