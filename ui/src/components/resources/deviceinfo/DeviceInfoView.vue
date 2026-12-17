<template>
  <v-dialog
    v-model="show"
    width="90%"
    height="90%"
    scrollable
    @click:outside="onCloseButtonClicked"
  >
    <template #default="{}">
      <v-card
        v-if="show"
        height="90%"
        min-height="90%"
      >
        <v-toolbar
          color="primary"
          theme="dark"
        >
          <v-toolbar-title>
            {{ resource.hostname }}
          </v-toolbar-title>
          <v-spacer />
          <ChangeControlToggle
            :resource-id="resource.id"
            class="mr-2"
          />
          <v-btn
            icon="mdi-close"
            @click="onCloseButtonClicked"
          />
        </v-toolbar>

        <v-card-text>
          <v-tabs
            v-model="tab"
            color="secondary"
            stacked
          >
            <!-- Common -->
            <v-tab :value="1">
              <v-icon>mdi-information-outline</v-icon>
              Common
            </v-tab>

            <!-- Nameplate -->
            <v-tab :value="2">
              <v-icon>mdi-id-card</v-icon>
              Nameplate
            </v-tab>

            <!-- Hardware -->
            <v-tab :value="3">
              <v-icon>mdi-expansion-card</v-icon>
              Hardware
            </v-tab>

            <!-- Credentials -->
            <v-tab :value="4">
              <v-icon>mdi-lock-outline</v-icon>
              Credentials
            </v-tab>

            <!-- Firmware -->
            <v-tab :value="5">
              <v-icon>mdi-cellphone-arrow-down</v-icon>
              Firmware
            </v-tab>

            <!-- Capabilities -->
            <v-tab :value="6">
              <v-icon>mdi-toolbox</v-icon>
              Capabilities
            </v-tab>

            <!-- Submodels -->
            <v-tab :value="7">
              <v-icon>mdi-adjust</v-icon>
              Submodels
            </v-tab>

            <!-- Interfaces -->
            <v-tab :value="8">
              <v-icon>mdi-lan-connect</v-icon>
              Interfaces
            </v-tab>
          </v-tabs>

          <v-tabs-window v-model="tab">
            <!-- Common -->
            <v-tabs-window-item
              :value="1"
            >
              <DeviceInfoCommonView :resource-id="resource.id" />
            </v-tabs-window-item>

            <!-- Nameplate -->
            <v-tabs-window-item
              :value="2"
            >
              <DeviceInfoNameplateView :resource-id="resource.id" />
            </v-tabs-window-item>

            <!-- Hardware -->
            <v-tabs-window-item
              :value="3"
            >
              <DeviceInfoHardwareView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>

            <!-- Credentials -->
            <v-tabs-window-item
              :value="4"
            >
              <DeviceInfoCredentialsView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>

            <!-- Firmware -->
            <v-tabs-window-item
              :value="5"
            >
              <DeviceInfoFirmwareView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>

            <!-- Capabilities -->
            <v-tabs-window-item
              :value="6"
            >
              <DeviceInfoCapabilitiesView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>

            <!-- Submodels -->
            <v-tabs-window-item
              :value="7"
            >
              <DeviceInfoSubmodelsView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>

            <!-- Interfaces -->
            <v-tabs-window-item
              :value="8"
            >
              <DeviceInfoInterfacesView
                :resource-id="resource.id"
              />
            </v-tabs-window-item>
          </v-tabs-window>
        </v-card-text>

        <v-card-actions class="justify-end">
          <v-btn
            variant="text"
            @click="onCloseButtonClicked"
          >
            Close
          </v-btn>
        </v-card-actions>
      </v-card>
    </template>
  </v-dialog>
</template>

<script setup>
import {ref, watch} from 'vue';
import DeviceInfoSubmodelsView from "@/components/resources/deviceinfo/DeviceInfoSubmodelsView.vue";
import DeviceInfoNameplateView from "@/components/resources/deviceinfo/DeviceInfoNameplateView.vue";
import DeviceInfoHardwareView from "@/components/resources/deviceinfo/DeviceInfoHardwareView.vue";
import DeviceInfoCommonView from "@/components/resources/deviceinfo/common/DeviceInfoCommonView.vue";
import DeviceInfoFirmwareView from "@/components/resources/deviceinfo/firmware/DeviceInfoFirmwareView.vue";
import DeviceInfoCapabilitiesView from "@/components/resources/deviceinfo/DeviceInfoCapabilitiesView.vue";
import DeviceInfoInterfacesView from "@/components/resources/deviceinfo/DeviceInfoInterfacesView.vue";
import DeviceInfoCredentialsView from "@/components/resources/deviceinfo/DeviceInfoCredentialsView.vue";
import ChangeControlToggle from "@/components/change_requests/ChangeControlToggle.vue";

const emit = defineEmits(['closed']);

const props = defineProps({
  resource: {
    type: Object,
    default: null,
  },
  section: {
    type: String,
    default: 'common',
  }
});


const tab = ref(null);
const show = ref(false);

watch(() => props.resource, () => {
  show.value = props.resource !== null;

  switch (props.section) {
    case 'common':
      tab.value = 1;
      break;
    case 'nameplate':
      tab.value = 2;
      break;
    case 'hardware':
      tab.value = 3;
      break;
    case 'firmware':
      tab.value = 4;
      break;
    case 'submodels':
      tab.value = 5;
      break;
    case 'interfaces':
      tab.value = 8;
      break;
    default:
      tab.value = 1;
  }
});

const onCloseButtonClicked = () => {
  emit('closed');
};
</script>
