<script setup lang="ts">
import {computed, ref} from "vue";
import {storeToRefs} from "pinia";
import {useToast} from "vue-toast-notification";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {useCapabilityUtils} from "@/utils/capabilityUtils";
import CapabilityParamsDialog from "@/components/resources/capabilities/CapabilityParamsDialog.vue";
import {useCapabilitiesStore} from "@/stores/capabilitiesStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useUserStore} from "@/stores/userStore";
import {fallbackLogo} from "@/components/capabilities/capabilityForm";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import type {RowAction} from "@/components/tables/rowActions";

/**
 * Actions menu of a device row: the capabilities of the device (install, install without running the playbook,
 * uninstall) as a submenu, followed by the `extraItems` of the caller (e.g. the terminal). Replaces the former
 * CapabilitiesButton.
 */
const props = withDefaults(defineProps<{
  resourceId: string;
  extraItems?: RowAction[];
}>(), {extraItems: () => []});

const $toast = useToast();

const selectedCapabilityId = ref<string | undefined>(undefined);
const selectedSkipInstall = ref(false);
const showCapabilityParamsDialog = ref(false);

const userStore = useUserStore();
const resourceDevicesStore = useResourceDevicesStore();
const {resourceById} = storeToRefs(resourceDevicesStore);
const capabilitiesStore = useCapabilitiesStore();
const {availableDeviceCapabilities, isCapabilityInstalledOnResource} = storeToRefs(capabilitiesStore);
const capabilityUtils = useCapabilityUtils();

const insertWhiteSpaceInCamelCase = (string: string) => string.replace(/([A-Z])/g, ' $1').trim();

const addCapability = (capabilityId: string, skipInstall: boolean, configParameterMap: Record<string, unknown>) => {
  ResourceManagementClient.capabilityApi.installCapabilityOnDevice(props.resourceId, capabilityId, userStore.fullPathUserGroupId, configParameterMap, skipInstall)
      .then()
      .catch((e: unknown) => {
        logRequestError(e);
        $toast.error(`Failed to install capability '${capabilitiesStore.capabilityById(capabilityId).name}' on device '${resourceById.value(props.resourceId).hostname}'`);
      });
};

const removeCapability = (capabilityId: string) => {
  ResourceManagementClient.capabilityApi.removeCapabilityFromDevice(props.resourceId, capabilityId)
      .then()
      .catch((e: unknown) => {
        logRequestError(e);
        $toast.error(`Failed to uninstall capability '${capabilitiesStore.capabilityById(capabilityId).name}' on device '${resourceById.value(props.resourceId).hostname}'`);
      });
};

const onInstallClicked = (capabilityId: string, skipInstall: boolean) => {
  if (capabilityUtils.isDefineCapabilityDialogRequired(capabilityId, skipInstall)) {
    selectedCapabilityId.value = capabilityId;
    selectedSkipInstall.value = skipInstall;
    showCapabilityParamsDialog.value = true;
  } else {
    addCapability(capabilityId, skipInstall, {});
  }
};

const onCapabilityParamsDialogConfirmed = (capabilityParametersMap: Record<string, unknown>) => {
  addCapability(selectedCapabilityId.value!, selectedSkipInstall.value, capabilityParametersMap);
  showCapabilityParamsDialog.value = false;
};

const capabilityEntries = (): RowAction[] => {
  const resource = resourceById.value(props.resourceId);
  const remoteAccess = resource?.remoteAccessAvailable;
  return capabilityUtils.getUniqueCapabilityClasses().flatMap((capabilityClass: string): RowAction[] => [
    {key: `class-${capabilityClass}`, header: true, title: insertWhiteSpaceInCamelCase(capabilityClass)},
    ...capabilityUtils.getCapabilitiesByCapabilityClass(capabilityClass).flatMap((capability: {id: string; name: string; logo?: string}): RowAction[] =>
        isCapabilityInstalledOnResource.value(resource, capability.id)
            ? [{
              key: `uninstall-${capability.id}`,
              title: `Uninstall ${capability.name}`,
              icon: capability.logo || fallbackLogo(capability.name),
              color: 'error',
              onClick: () => removeCapability(capability.id),
            }]
            : [
              {
                key: `install-${capability.id}`,
                title: `Install ${capability.name}`,
                icon: capability.logo || fallbackLogo(capability.name),
                color: 'primary',
                disabled: !remoteAccess,
                onClick: () => onInstallClicked(capability.id, false),
              },
              {
                key: `skip-${capability.id}`,
                title: `Register ${capability.name} (skip install)`,
                icon: 'mdi-skip-next',
                color: 'primary',
                hidden: !capabilityUtils.isCapabilitySkipable(capability),
                onClick: () => onInstallClicked(capability.id, true),
              },
            ]),
  ]);
};

const items = computed<RowAction[]>(() => {
  const resource = resourceById.value(props.resourceId);
  return [
    {
      key: 'capabilities',
      title: 'Capabilities',
      icon: 'mdi-mushroom-outline',
      disabled: !!resource?.clusterMember || availableDeviceCapabilities.value.length === 0,
      children: capabilityEntries(),
    },
    ...props.extraItems,
  ];
});
</script>

<template>
  <div>
    <RowActionsMenu :items="items" />
    <CapabilityParamsDialog
      :show="showCapabilityParamsDialog"
      :capability-id="selectedCapabilityId"
      :resource-id="props.resourceId"
      :skip-install="selectedSkipInstall"
      @confirmed="onCapabilityParamsDialogConfirmed"
      @canceled="showCapabilityParamsDialog = false"
    />
  </div>
</template>
