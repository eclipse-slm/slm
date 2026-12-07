<template>
  <!-- ma-n3/pa-3 fill the padding of the material card heading (Vuetify 4 rows have no negative margins) -->
  <div class="bg-secondary ma-n3 pa-3 text-display-small font-weight-light">
    {{ text }}
  </div>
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