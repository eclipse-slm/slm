import {useDeviceNamesStore} from "@/stores/deviceNamesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";

/** Names of what a service runs on: a device or a cluster. */
export function useTargetNames() {
  const devices = useDeviceNamesStore();
  const clusters = useResourceClustersStore();

  const clusterName = (id?: string | null): string | undefined => id ? clusters.clusterById(id)?.name : undefined;

  function targetName(id?: string | null): string {
    if (!id) {
      return '–';
    }
    return clusterName(id) ?? devices.nameOf(id) ?? id.substring(0, 8);
  }

  /** Address of the device, for links to its ports. */
  function targetIp(id?: string | null): string | undefined {
    if (!id || clusterName(id)) {
      return undefined;
    }
    devices.nameOf(id); // loads the device if necessary
    return devices.devices[id]?.ip ?? undefined;
  }

  return {targetName, targetIp, clusterName};
}
