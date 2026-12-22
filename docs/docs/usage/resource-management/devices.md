# Devices

Devices (in the API: *resources*) are the computers SLM manages – edge devices, industrial PCs, servers or VMs. A
device is the target for [capabilities](./capabilities) and, once a deployment capability is installed, for service
deployments.

## Device instances

::: info GO TO
Devices > Instances
:::

The overview lists all devices you have access to, together with their installed capabilities and the state of their
remote access. New devices are added

- manually with the `+` button (see [First Steps – Step 1](/docs/getting-started/first-steps/step1-add-resource)),
- from a [discovery](./discovery) run, or
- in bulk with the [Excel importer](/docs/getting-started/import#resource-management).

A device has the following basic properties: hostname, IP address, optional asset ID, location and firmware version.

### Remote access

To install capabilities or deploy services, SLM needs remote access to the device. A remote access consists of a
connection type, a port and a [credential](/docs/usage/common/credential-management):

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
Devices > Types
:::

Device types are not maintained manually. SLM groups devices automatically by manufacturer name and product type taken
from their **digital nameplate** (AAS submodel *Nameplate*). Device types are used to manage firmware versions for all
devices of a type, see [Firmware Update](./firmware-update).

## Locations

Devices can be assigned to a location. Locations are simple named entries; they can also be created by the
[importer](/docs/getting-started/import#resource-management) from the `Locations` sheet.

## Digital twin (Asset Administration Shell)

For every device SLM creates an [Asset Administration Shell](https://industrialdigitaltwin.org/) (AAS) in the
Eclipse BaSyx infrastructure. It has the ID `Resource_<device-id>` and contains these submodels:

| Submodel | Semantic ID | Content |
|---|---|---|
| Nameplate | `https://admin-shell.io/idta/nameplate/3/0/Nameplate` | Digital nameplate (IDTA 02006-3-0), only created if none exists yet |
| DeviceInfo | `https://eclipse.dev/slm/aas/sm/DeviceInfo` | ID, IP, hostname, asset ID, firmware version |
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
