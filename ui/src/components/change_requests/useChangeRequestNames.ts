import type {ChangeRequest} from "@/api/service-management/client";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {changeSummary} from "@/utils/changeRequests";

/** Readable names of what a change request refers to by id: service, device and versions. */
export function useChangeRequestNames() {
  const instancesStore = useServiceInstancesStore();
  const offeringsStore = useServiceOfferingsStore();
  const {targetName} = useTargetNames();

  function load() {
    if (instancesStore.services.length === 0) {
      instancesStore.getServices();
    }
    offeringsStore.getServiceOfferings();
  }

  const instance = (cr: ChangeRequest) => instancesStore.services.find(service => service.id === cr.targetServiceInstanceId);

  function offering(cr: ChangeRequest) {
    // Requests for an instance the user cannot see still name its versions
    return offeringsStore.serviceOfferingById(cr.serviceOfferingId ?? instance(cr)?.serviceOfferingId)
      ?? offeringsStore.serviceOfferings.find(candidate => candidate.versions
        ?.some(version => version.id === (cr.toVersionId ?? cr.fromVersionId)));
  }

  const targetId = (cr: ChangeRequest) => cr.targetResourceId ?? instance(cr)?.resourceId;
  const versionName = (cr: ChangeRequest, id?: string) => offeringVersion(offering(cr), id)?.version ?? id?.substring(0, 8);

  const summary = (cr: ChangeRequest) => changeSummary(cr, {
    service: offering(cr)?.name,
    target: targetId(cr) ? targetName(targetId(cr)) : undefined,
    from: versionName(cr, cr.fromVersionId),
    to: versionName(cr, cr.toVersionId),
  });

  /** Versions are changed by id; people know them by their number. */
  const changedValue = (cr: ChangeRequest, value?: string) =>
    (value && offeringVersion(offering(cr), value)?.version) || value || '–';

  return {changedValue, load, offering, targetId, targetName, summary};
}
