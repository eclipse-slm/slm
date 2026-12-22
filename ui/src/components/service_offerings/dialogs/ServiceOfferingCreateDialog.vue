<template>
  <custom-dialog
    :title="$t('catalog.vendors.addOffering')"
    :show="show"
    width="640"
    hide-actions
    @canceled="$emit('canceled')"
  >
    <template #content>
      <div class="slm-choices">
        <button
          v-for="[type, icon] in [['manual', 'mdi-playlist-edit'], ['git', 'mdi-git']]"
          :key="type"
          type="button"
          @click="onAddServiceOfferingClicked(type)"
        >
          <span class="slm-card__icon"><v-icon :icon="icon" /></span>
          <strong>{{ $t(`catalog.vendors.create.${type}`) }}</strong>
          <span class="text-muted">{{ $t(`catalog.vendors.create.${type}Text`) }}</span>
        </button>
      </div>
    </template>
  </custom-dialog>
</template>

<script>
import CustomDialog from "@/components/base/CustomDialog.vue";

export default {
  name: "ServiceOfferingCreateDialog",
  components: {
    CustomDialog,
  },
  props: {
    show: {
      default: false,
      type: Boolean
    },
    serviceVendorId: {
      required: true,
      type: String
    }
  },
  emits: ['canceled', 'selected'],
  methods: {
    onAddServiceOfferingClicked (creationType) {
      this.$emit('selected')
      this.$router.push({ path: `/services/vendors/${this.serviceVendorId}/offerings`, query: {creationType: creationType} })
    },
  }
}
</script>

<style lang="scss">
.slm-choices {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
  gap: 14px;

  > button {
    display: grid;
    gap: 6px;
    justify-items: start;
    align-content: start;
    padding: 18px;
    border: 1px solid rgb(var(--v-theme-line));
    border-radius: 12px;
    text-align: left;

    &:hover { border-color: rgb(var(--v-theme-accent)); }
  }

  strong { font-weight: 600; color: rgb(var(--v-theme-heading)); }
}
</style>
