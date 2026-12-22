<template>
  <div
    class="slm-views"
    role="group"
    :aria-label="$t('devices.views')"
  >
    <v-chip
      :variant="isFiltered(filter) ? 'outlined' : 'flat'"
      :color="isFiltered(filter) ? undefined : 'secondary'"
      :aria-pressed="!isFiltered(filter)"
      @click="emit('apply', {name: '', filter: {}})"
    >
      {{ $t('devices.all') }}
    </v-chip>
    <v-chip
      v-for="view in views"
      :key="view.name"
      :variant="current === view ? 'flat' : 'outlined'"
      :color="current === view ? 'secondary' : undefined"
      :aria-pressed="current === view"
      closable
      :close-label="$t('devices.viewRemove', {name: view.name})"
      @click="emit('apply', view)"
      @click:close="remove(view.name)"
    >
      {{ view.name }}
    </v-chip>
    <v-menu
      v-if="isFiltered(filter) && !current"
      v-model="open"
      :close-on-content-click="false"
    >
      <template #activator="{ props: menu }">
        <v-btn
          v-bind="menu"
          size="small"
          prepend-icon="mdi-bookmark-plus-outline"
        >
          {{ $t('devices.viewSave') }}
        </v-btn>
      </template>
      <v-card
        class="pa-4"
        width="320"
      >
        <form @submit.prevent="submit">
          <v-text-field
            v-model="name"
            :label="$t('devices.viewName')"
            maxlength="40"
            autofocus
            hide-details
          />
          <p class="text-muted my-3">
            {{ $t('devices.viewHint') }}
          </p>
          <v-btn
            type="submit"
            color="primary"
            :disabled="!name.trim()"
          >
            {{ $t('devices.save') }}
          </v-btn>
        </form>
      </v-card>
    </v-menu>
  </div>
</template>

<script setup lang="ts">
import {computed, ref, toRef} from 'vue';
import type {DeviceFilter, DeviceSort} from '@/api/resource-management/resourceQueryApi';
import {isFiltered} from '@/components/resources/list/deviceListQuery';
import {useSavedViews, type SavedView} from '@/components/resources/list/savedViews';
import {useUserStore} from '@/stores/userStore';

const props = defineProps<{filter: DeviceFilter, sort?: DeviceSort, direction?: 'asc' | 'desc'}>();
const emit = defineEmits<{apply: [SavedView]}>();

const {views, save, remove, viewOf} = useSavedViews(toRef(useUserStore(), 'userId'));
const current = computed(() => viewOf.value(props.filter));

const open = ref(false);
const name = ref('');

function submit() {
  if (name.value.trim()) {
    save({name: name.value.trim(), filter: props.filter, sort: props.sort, direction: props.direction});
    name.value = '';
    open.value = false;
  }
}
</script>

<style lang="scss">
.slm-views { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
</style>
