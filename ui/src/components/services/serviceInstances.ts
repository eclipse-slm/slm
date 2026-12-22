import type {ServiceInstance, ServiceOfferingDTOApi, ServiceOfferingVersionDTOShort} from "@/api/service-management/client";

export interface VersionChange {
  versionId: string;
  version: string;
  newer: boolean;
}

/** One line of the service list; a service in several groups has one row per group. */
export interface ServiceRow {
  rowId: string;
  instance: ServiceInstance & {markedForDelete?: boolean};
  name: string;
  version: string;
  target: string;
  updateAvailable: boolean;
  groupName?: string;
}

export interface ServiceFilter {
  text?: string | null;
  /** Offering version, see versionKey. */
  versionId?: string | null;
  updateAvailable?: boolean;
}

export function offeringVersion(offering?: ServiceOfferingDTOApi, versionId?: string | null): ServiceOfferingVersionDTOShort | undefined {
  return offering?.versions?.find(version => version.id === versionId);
}

/** Versions an instance can change to, newest first. Same rule as the service: the creation date decides. */
export function versionChanges(offering?: ServiceOfferingDTOApi, currentVersionId?: string | null): VersionChange[] {
  const created = (version?: ServiceOfferingVersionDTOShort) => new Date(version?.created ?? 0).getTime();
  const current = offeringVersion(offering, currentVersionId);
  if (!current) {
    return [];
  }
  return (offering?.versions ?? [])
    .filter(version => version.id && created(version) !== created(current))
    .sort((a, b) => created(b) - created(a))
    .map(version => ({versionId: version.id!, version: version.version ?? '', newer: created(version) > created(current)}));
}

/** Links to the published ports of a service; empty without ports or as long as the address is not known. */
export function portLinks(instance: ServiceInstance, ip?: string | null): {text: string, link: string}[] {
  const ports = instance.metaData?.ports;
  if (!ports || !ip) {
    return [];
  }
  try {
    return (JSON.parse(ports) as (string | number)[]).map(port => ({text: String(port), link: `http://${ip}:${port}`}));
  } catch {
    return [];
  }
}

export function filterServices(rows: ServiceRow[], filter: ServiceFilter): ServiceRow[] {
  const text = (filter.text ?? '').trim().toLowerCase();
  return rows.filter(row => (!filter.versionId || row.instance.serviceOfferingVersionId === filter.versionId)
    && (!filter.updateAvailable || row.updateAvailable)
    && (!text || [row.name, row.version, row.target, row.instance.id, ...(row.instance.tags ?? [])]
      .some(value => value?.toLowerCase().includes(text))));
}

/** One row per group of the instance; instances without a group come below noGroup. */
export function groupServices(rows: ServiceRow[], groupName: (id: string) => string | undefined, noGroup: string): ServiceRow[] {
  return rows.flatMap(row => {
    const groupIds = row.instance.groupIds ?? [];
    return groupIds.length === 0
      ? [{...row, groupName: noGroup}]
      : groupIds.map(id => ({...row, rowId: `${row.rowId}_${id}`, groupName: groupName(id) ?? id}));
  });
}
