<script setup lang="ts">
import {useGatedResourceJobsStore} from "@/stores/gatedResourceJobsStore";
import {computed, ref} from "vue";
import {useI18n} from "vue-i18n";
import {storeToRefs} from "pinia";
import {useToast} from "@/utils/toast";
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
import type {ResourceDTO} from "@/api/resource-management/client";

/**
 * Actions menu of a device row: the capabilities of the device (install, install without running the playbook,
 * uninstall) as a submenu, followed by the `extraItems` of the caller (e.g. the terminal). Replaces the former
 * CapabilitiesButton.
 */
const props = withDefaults(defineProps<{
  resourceId: string;
  /** The device if the caller has it, otherwise it is taken from the store of opened devices */
  resource?: ResourceDTO;
  extraItems?: RowAction[];
}>(), {resource: undefined, extraItems: () => []});

const $toast = useToast();
const {t} = useI18n();

const selectedCapabilityId = ref<string | undefined>(undefined);
const selectedSkipInstall = ref(false);
const showCapabilityParamsDialog = ref(false);

const userStore = useUserStore();
const resourceDevicesStore = useResourceDevicesStore();
const resource = computed(() => props.resource ?? resourceDevicesStore.resourceById(props.resourceId));
const deviceName = () => resource.value?.hostname || resource.value?.ip || props.resourceId;
const capabilitiesStore = useCapabilitiesStore();
const {availableDeviceCapabilities, isCapabilityInstalledOnResource} = storeToRefs(capabilitiesStore);
const capabilityUtils = useCapabilityUtils();

// Compatibility of the capabilities with the device (from its target runtime), loaded when the menu opens
interface Compatibility { compatible: boolean; status?: string; message?: string }
const compatibility = ref<Record<string, Compatibility>>({});

const loadCompatibility = () => {
  ResourceManagementClient.capabilityApi.getCapabilityCompatibilityOfResource(props.resourceId)
      .then(response => {
        compatibility.value = Object.fromEntries((response.data ?? []).map(entry => [entry.capabilityId, entry]));
      })
      .catch(logRequestError);
};

const incompatibleReason = (capabilityId: string): string | undefined => {
  const entry = compatibility.value[capabilityId];
  if (!entry || entry.compatible) return undefined;
  return entry.status === 'NOT_PROFILED'
      ? t('devices.notProfiled')
      : `${t('devices.notCompatible')}${entry.message ? ': ' + entry.message : ''}`;
};

const anyNotProfiled = () => Object.values(compatibility.value).some(entry => entry.status === 'NOT_PROFILED');

const probeDevice = () => {
  ResourceManagementClient.targetRuntimeApi.probeTargetRuntimeOfResource(props.resourceId)
      .then(() => $toast.info(t('devices.rowActions.profileStarted', {device: deviceName()})))
      .catch(error => {
        $toast.error(t('devices.rowActions.profileFailed', {device: deviceName()}));
        logRequestError(error);
      });
};

const insertWhiteSpaceInCamelCase = (string: string) => string.replace(/([A-Z])/g, ' $1').trim();

const addCapability = (capabilityId: string, skipInstall: boolean, configParameterMap: Record<string, unknown>) => {
  ResourceManagementClient.capabilityApi.installCapabilityOnDevice(props.resourceId, capabilityId, userStore.fullPathUserGroupId, configParameterMap, skipInstall)
      .then(response => useGatedResourceJobsStore().noticeIfWaiting(response))
      .catch((e: unknown) => {
        logRequestError(e);
        $toast.error(t('devices.rowActions.installFailed', {name: capabilitiesStore.capabilityById(capabilityId).name, device: deviceName()}));
      });
};

const removeCapability = (capabilityId: string) => {
  ResourceManagementClient.capabilityApi.removeCapabilityFromDevice(props.resourceId, capabilityId)
      .then(response => useGatedResourceJobsStore().noticeIfWaiting(response))
      .catch((e: unknown) => {
        logRequestError(e);
        $toast.error(t('devices.rowActions.uninstallFailed', {name: capabilitiesStore.capabilityById(capabilityId).name, device: deviceName()}));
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
  const remoteAccess = resource.value?.remoteAccessAvailable;
  return capabilityUtils.getUniqueCapabilityClasses().flatMap((capabilityClass: string): RowAction[] => [
    {key: `class-${capabilityClass}`, header: true, title: insertWhiteSpaceInCamelCase(capabilityClass)},
    ...capabilityUtils.getCapabilitiesByCapabilityClass(capabilityClass).flatMap((capability: {id: string; name: string; logo?: string}): RowAction[] =>
        resource.value && isCapabilityInstalledOnResource.value(resource.value, capability.id)
            ? [{
              key: `uninstall-${capability.id}`,
              title: t('devices.rowActions.uninstall', {name: capability.name}),
              icon: capability.logo || fallbackLogo(capability.name),
              color: 'error',
              onClick: () => removeCapability(capability.id),
            }]
            : [
              {
                key: `install-${capability.id}`,
                title: t('devices.rowActions.install', {name: capability.name}),
                icon: capability.logo || fallbackLogo(capability.name),
                color: 'primary',
                disabled: !remoteAccess || !!incompatibleReason(capability.id),
                tooltip: incompatibleReason(capability.id),
                onClick: () => onInstallClicked(capability.id, false),
              },
              {
                key: `skip-${capability.id}`,
                title: t('devices.rowActions.register', {name: capability.name}),
                icon: 'mdi-skip-next',
                color: 'primary',
                hidden: !capabilityUtils.isCapabilitySkipable(capability),
                onClick: () => onInstallClicked(capability.id, true),
              },
            ]),
  ]).concat(anyNotProfiled() ? [
    {key: 'probe-divider', divider: true},
    {
      key: 'probe',
      title: t('devices.rowActions.profile'),
      icon: 'mdi-magnify-scan',
      disabled: !remoteAccess,
      onClick: probeDevice,
    },
  ] : []);
};

const items = computed<RowAction[]>(() => {
  return [
    {
      key: 'capabilities',
      title: t('devices.capabilities'),
      icon: 'mdi-mushroom-outline',
      disabled: !!resource.value?.clusterMember || availableDeviceCapabilities.value.length === 0,
      children: capabilityEntries(),
    },
    ...props.extraItems,
  ];
});
</script>

<template>
  <div>
    <RowActionsMenu
      :items="items"
      @opened="loadCompatibility"
    />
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
