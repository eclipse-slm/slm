# Devices

Devices (in the API: *resources*) are the computers SLM manages – edge devices, industrial PCs, servers or VMs. A
device is the target for [capabilities](./capabilities) and, once a deployment capability is installed, for service
deployments.

## List of devices

::: info GO TO
Devices > All devices
:::

The list shows all devices you have access to, page by page. New devices are added

- manually with **Add device** (see [First Steps – Step 1](/docs/getting-started/first-steps/step1-add-resource)),
- from a [discovery](./discovery) run, or
- in bulk with the [Excel importer](/docs/getting-started/import#resource-management).

A device has the following basic properties: hostname, IP address, optional asset ID, location and firmware version.

### Search, filters and saved views

Search by name, IP address or product, and filter by location, product, manufacturer, capability or state (update
available, no capabilities, no location). The numbers next to the values show how many devices they match. Click a column
header to sort. The address of the page contains search, filters and sorting, so you can share it as a link.

Click **Save view** to keep the current filters under a name. Saved views appear above the list. They are kept in this
browser only.

**Columns** in the menu of the page (three dots) shows, hides and moves the columns. This is also kept in this browser
only.

### Change several devices at once

Select devices with the checkboxes. **Select all** extends the selection to all devices that match the filter. The bar
above the list then offers:

- **Install capability** installs one capability on the selected devices that do not have it yet, at most 200 at a time.
- **Set location** assigns a location, or removes it.
- **Delete** deletes the devices, at most 200 at a time. Devices that could not be deleted stay selected.

Installing and deleting handle one device after the other. Keep the page open until they are finished. You can stop
them, and they stop by themselves when more than 5 % of the devices, and at least two, fail. Installing only starts the
jobs; you find their results under **Jobs**.

### Device page

Click a row for a preview, or the name to open the page of the device. Its tabs show an overview with the remote access
and the recent jobs, the services, capabilities, firmware, nameplate, hardware, credentials, submodels and interfaces of
the device. The menu at the top right installs and removes capabilities and deletes the device.

### Remote access

To install capabilities or deploy services, SLM needs remote access to the device. A remote access consists of a
connection type, a port and a [credential](/docs/usage/common/credential-management). You add it together with the device or
later with `+` next to **Remote access** in the tab **Overview** of the device:

| Connection type | Default port | Typical use |
|---|---|---|
| `ssh` | 22 | Linux devices (user must be in group `sudo`) |
| `WinSsh` | 22 | Windows devices with OpenSSH |
| `WinRM` | 5985 | Windows devices with Windows Remote Management |
| `http` | – | API based targets (e.g. Portainer) |
| `tcp` | – | Other TCP based targets |

Credentials can be of type *username / password* or *key pair*. They are stored in Vault and can be reused for several
devices.

### Ownership

Every device belongs to the user who created it. When the device is created, SLM creates an access control policy for
the owner's user group in the database of the Resource Management and grants the group access to the device's secrets
in Vault. Other users do not see the device (administrators see all devices).

## Device types

::: info GO TO
Devices > Device types
:::

Device types are not maintained manually. SLM groups devices automatically by manufacturer name and product type taken
from their **digital nameplate** (AAS submodel *Nameplate*). Device types are used to manage firmware versions for all
devices of a type, see [Firmware Update](./firmware-update).

## Locations

::: info GO TO
Devices > All devices > Locations
:::

This view shows for every location how many devices stand there and how many of them have a firmware update. Click a
location to list its devices. Administrators (role `slm-admin`) manage the locations: **Add location** creates a
location, and the menu of a location (three dots) adds a location below it, edits it or deletes it. All users see the
locations and assign their devices to them. Assign a device on its page with **Change** next to its location, or many devices at
once in the list with **Set location**.

Devices can be assigned to a location. Locations form a tree, for example plant, hall and line: each can have a parent
location and one of the levels site, area or line (in the API `SITE`, `AREA` and `LINE`); both are optional. Names are unique below the same parent.
Locations can also be created by the [importer](/docs/getting-started/import#resource-management) from the `Locations`
sheet, if an administrator runs the import.

A location can only be deleted when no devices are assigned to it and no other locations are below it.

## Search and mass changes via the API

`GET /resource-management/resources` returns all devices at once. For installations with thousands of devices there are
endpoints that filter, sort and count in the database:

| Endpoint | Purpose |
|---|---|
| `GET /resources/query` | One page of the devices that match a filter (`q`, `locationId`, `product`, `manufacturer`, `capabilityId`, `state`), sorted by `sort` and `direction` |
| `GET /resources/query/facets` | Number of devices per value of each filter |
| `GET /resources/query/ids` | IDs of all devices that match a filter |
| `POST /resources/lookup` | Hostname and IP address of given devices |
| `GET /resources/summary` | Numbers of all devices, per location and per available firmware update |
| `PUT /resources/bulk/location` | Set or remove the location of many devices, given by their IDs or by a filter |

Applications built on SLM can add sort orders and filters, see
[Extending the device list](/docs/development/project-structure#extending-the-device-list). Their filters are passed as
`filter=<key>:<value>`; the facets name the keys and values.

A filter by location includes the locations below it. All endpoints only consider the devices you have access to.

Product, manufacturer and available firmware version come from the digital twin of the device. The Resource Management
keeps a copy of them for the search. It is updated when a device or its submodels are changed via SLM, and for all
devices every 6 hours, to notice submodels changed by others. The interval is set with the property
`resource-management.search-data.refresh-interval` (`0` turns the periodic update off).

## Digital twin (Asset Administration Shell)

For every device SLM creates an [Asset Administration Shell](https://industrialdigitaltwin.org/) (AAS) in the
Eclipse BaSyx infrastructure. It has the ID `Resource_<device-id>` and contains these submodels:

| Submodel | Semantic ID | Content |
|---|---|---|
| Nameplate | `https://admin-shell.io/idta/nameplate/3/0/Nameplate` | Digital nameplate (IDTA 02006-3-0), only created if none exists yet |
| DeviceInfo | `https://eclipse.dev/slm/aas/sm/DeviceInfo` | ID, IP, hostname, asset ID, firmware version |
| LocationHierarchy | `https://admin-shell.io/idta/HierarchicalStructures/1/1/Submodel` | Location of the device and the locations above it (IDTA 02011-1-1, archetype `OneUp`), only for devices with a location |
| PlatformResources | `https://eclipse.dev/slm/aas/sm/PlatformResources` | Platform resource metrics, served by the SLM monitoring service |

[Profilers](./profiler) and the information service add further submodels. Additional submodels can be uploaded via the API
(`POST /resource-management/resources/{id}/submodels`). The shells can be browsed with the BaSyx AAS web UI at `https://<host>/aas/ui/`.

Submodels of a resource can be exported as an AASX file, for example as a backup, with
`GET /resource-management/resources/{id}/submodels/aasx`. The caller needs the same access as for reading the
submodels. Without parameters all submodels are exported except the platform submodels listed above, which Resource
Management maintains itself. With `idShort` and/or `submodelId` (both can be repeated) only the submodels with one of
these idShorts or IDs are exported; the platform submodels can be selected this way as well. The answer is `404` if no
submodel matches. The concept descriptions the submodels refer to are included; supplementary files of submodels are
not. The file can be imported again with `POST /resource-management/resources/{id}/submodels` (also into another
resource) and yields the same submodel IDs.

Submodels are the basis for **service requirements**: a service offering can require certain submodel properties, and
only devices whose AAS fulfills them are offered as deployment targets.
