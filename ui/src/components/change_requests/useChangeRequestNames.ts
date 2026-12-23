import {useI18n} from "vue-i18n";
import type {ChangeRequest} from "@/api/service-management/client";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {changedResource, changeSummary} from "@/utils/changeRequests";

/** Readable names of what a change request refers to by id: service, device and versions. */
export function useChangeRequestNames() {
  const instancesStore = useServiceInstancesStore();
  const offeringsStore = useServiceOfferingsStore();
  const {targetName} = useTargetNames();
  const {t, te} = useI18n();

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

  /** The device, or the number of devices if the request changes several. */
  function target(cr: ChangeRequest) {
    if (targetId(cr)) return targetName(targetId(cr));
    const devices = new Set((cr.changes ?? []).map(change => changedResource(change.key)?.id).filter(Boolean));
    if (devices.size > 1) return t('changes.summary.devices', {count: devices.size});
    return devices.size === 1 ? targetName([...devices][0]) : undefined;
  }

  const summary = (cr: ChangeRequest) => changeSummary(cr, {
    service: offering(cr)?.name,
    target: target(cr),
    from: versionName(cr, cr.fromVersionId),
    to: versionName(cr, cr.toVersionId),
  });

  /** Versions are changed by id; people know them by their number. */
  const changedValue = (cr: ChangeRequest, value?: string) =>
    (value && offeringVersion(offering(cr), value)?.version) || value || '–';

  /** Jobs on devices are listed as resource.<id>.<kind of job>; every other setting keeps its key. */
  function changedName(key?: string) {
    const resource = changedResource(key);
    if (!resource) return key;
    const kind = `ProductionWindows.JobTypes.${resource.kind}`;
    return `${targetName(resource.id)}: ${te(kind) ? t(kind) : resource.kind}`;
  }

  return {changedName, changedValue, load, offering, targetId, targetName, summary};
}
