<template>
  <div class="d-flex flex-wrap justify-space-between ga-3 mt-5">
    <v-btn
      size="large"
      @click="$emit('back')"
    >
      {{ back }}
    </v-btn>
    <v-btn
      size="large"
      color="primary"
      :type="submit ? 'submit' : 'button'"
      :loading="loading"
      @click="$emit('next')"
    >
      {{ next }}
    </v-btn>
  </div>
</template>

<script setup lang="ts">
/** Buttons below a wizard step; with `submit` the form around them is submitted instead of listening to `next`. */
defineProps<{back: string, next: string, submit?: boolean, loading?: boolean}>();
defineEmits<{back: [], next: []}>();
</script>
