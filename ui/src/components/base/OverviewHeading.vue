<template>
  <h2 class="slm-heading">
    {{ text }}
  </h2>
</template>

<script>
export default {
  name: 'OverviewHeading',
  props: {
    text: {
      type: String,
      default: ""
    }
  }
}
</script>

<style lang="scss">
.slm-heading { font-size: 17px; font-weight: 600; line-height: 1.35; color: rgb(var(--v-theme-heading)); }
</style>
