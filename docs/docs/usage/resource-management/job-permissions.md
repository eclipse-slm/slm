# Who may start jobs

Jobs of the Resource Management change or inspect targets: installing and uninstalling capabilities, creating, scaling
and deleting clusters, firmware updates, profiler runs, the target runtime probe and discovery. They follow the same
rules as the jobs of the Service Management (deploy, update, undeploy).

## Role `slm-operator`

Starting such a job needs the realm role `slm-operator`. It is not assigned automatically: administrators
assign it to users in the [user management](/docs/usage/common/user-management#roles).
Requests with an API key are accepted as well.

Agents and devices never start jobs themselves, whatever other roles they have:

- identities with the role `slm-agent` or `slm-device`,
- tokens issued to one of the configured agent clients (`change-management.agent-clients`, environment variable
  `CHANGE_MANAGEMENT_AGENT_CLIENTS`, comma separated `azp` values), for example a gateway that exchanges the token of a
  user. Set the same list for the Resource Management and the Service Management.

These requests are refused with `403 Forbidden`.

## Change control

A resource can be put under change control (globally or per resource, in the change management settings of the Service
Management). Deployments on such a resource then need an approved change request.

Change requests do not cover jobs of the Resource Management yet. Jobs that change a resource under change control are
therefore refused with `409 Conflict`:

| Job | Resources checked |
|---|---|
| Install / uninstall a capability | the resource |
| Create a cluster | the member resources |
| Add / remove a cluster member | the cluster, its members and the added or removed resource |
| Delete a cluster | the cluster and its members |
| Start / activate a firmware update | the resource |

Users with the role `slm-admin` may still start these jobs; this is logged by the Resource Management. Profiler runs,
the target runtime probe and discovery only read from the targets and are not subject to change control.

The Resource Management asks the Service Management with its own service account whether a resource is under change
control. If the Service Management does not answer, the resource counts as under change control.
