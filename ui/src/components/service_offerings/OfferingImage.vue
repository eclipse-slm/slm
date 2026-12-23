<template>
  <div class="slm-offering-image">
    <img
      v-if="image"
      :src="image"
      alt=""
    >
    <v-icon
      v-else
      icon="mdi-package-variant-closed"
      size="40"
    />
  </div>
</template>

<script setup lang="ts">
/** Cover image of an offering or, without one, the logo of the vendor or an icon. */
import {computed, ref, watch} from 'vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import getImageUrl from '@/utils/imageUtil';

const props = defineProps<{
  offering: {id?: string, coverImage?: string | null, serviceVendorId?: string};
  /** Image of the form instead of the stored one */
  preview?: boolean;
}>();

const store = useServiceOfferingsStore();
const cover = ref<string>();
const image = computed(() => getImageUrl(props.preview ? props.offering.coverImage : cover.value)
  ?? getImageUrl(store.serviceVendorById(props.offering.serviceVendorId)?.logo));

watch(() => props.offering.id, async id => {
  cover.value = undefined;
  if (id && !props.preview) {
    const loaded = await store.getServiceOfferingImages(id);
    if (id === props.offering.id) {
      cover.value = loaded as string | undefined;
    }
  }
}, {immediate: true});
</script>

<style lang="scss">
.slm-offering-image {
  display: grid;
  place-items: center;
  height: 132px;
  overflow: hidden;
  background: rgb(var(--v-theme-soft));
  color: rgb(var(--v-theme-secondary));

  // Many logos are dark and meant for a light ground
  .v-theme--dark &:has(img) { background: #f4f8fb; }

  img { width: 100%; height: 100%; object-fit: contain; padding: 14px; min-height: 0; }
}
</style>
