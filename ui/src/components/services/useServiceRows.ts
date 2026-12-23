import type {ServiceInstance} from "@/api/service-management/client";
import {offeringVersion, type ServiceRow, versionChanges} from "@/components/services/serviceInstances";
import {useServiceName} from "@/components/services/useServiceName";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

/** What the list, the preview and the page of a service show of it: readable names and whether there is an update. */
export function useServiceRows() {
  const offeringsStore = useServiceOfferingsStore();
  const serviceName = useServiceName();
  const {targetName} = useTargetNames();

  return (instance: ServiceInstance): ServiceRow => {
    const offering = offeringsStore.serviceOfferingById(instance.serviceOfferingId);
    return {
      rowId: instance.id!,
      instance,
      name: serviceName(instance),
      version: offeringVersion(offering, instance.serviceOfferingVersionId)?.version ?? '',
      target: targetName(instance.resourceId),
      updateAvailable: versionChanges(offering, instance.serviceOfferingVersionId).some(change => change.newer),
    };
  };
}
