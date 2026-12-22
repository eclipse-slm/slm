# Access to Service Instances

A service instance belongs to its owners: the person who deployed it, or the owner groups of the target resource
(personal group `/users/<id>` or shared group `/userGroups/<name>`, see
[User Management](/docs/usage/common/user-management)). Besides the owners, single users, single clients (e.g. an
agent or the client of a device) and further groups can be given access to one instance, without a group per subject.

## Access levels

Each level includes the ones before it.

| Level | Allows |
|---|---|
| `READ` | See the instance: list, details, version and order history, change log, access list |
| `OPERATE` | Also run operations: update, roll back and undeploy (jobs), propose [change requests](/docs/usage/service-management/autonomy-policies) and include it in [rollouts](/docs/usage/service-management/service-rollouts) |
| `OWNER` | Also change the instance (its service instance groups) and decide who else has access |

Owners from the deployment have `OWNER`. Administrators (`slm-admin`) may do everything. The system identity of the
SLM (role `slm-system`, e.g. an approved change request) may read and operate every instance, but not change its access.

Agents, devices and other clients still pass the change control: with `OPERATE`, a job they start is held as a change
request like before (see [Autonomy Policies](/docs/usage/service-management/autonomy-policies)). The access level only
decides on which instances they may act at all.

When an agent asks for a new instance by a change request, the instance belongs to the owner groups the target
resource has when the change request is executed, and the agent gets `OPERATE`: it may follow up with further change
requests for its instance, but not take it over or change who has access.

## Owner group when ordering

When a user orders a service offering, the new instance belongs to the user. A user who is a member of a shared
group (`/userGroups/<name>`, see [User Management](/docs/usage/common/user-management)) can choose that group as
owner on the order page (field **Owner**, shown only if the user has a shared group). All members of the group then
have `OWNER` access to the instance. The order API takes the same choice as the optional field `ownerGroup`
(`/userGroups/<name>`) of the order body:

| Case | Result |
|---|---|
| no `ownerGroup` | the user owns the instance |
| group the caller is a member of | the group owns the instance |
| other group | `403` (administrators and the internal SLM services may use any shared group) |
| anything but `/userGroups/<name>` | `400` |

`owners` and `operators` in the order body are ignored; only change requests and jobs of the SLM itself set them.

## Subjects

| Type | Give | Stored as |
|---|---|---|
| `USER` | user name or Keycloak user id | personal subject `/users/<user id>` |
| `CLIENT` | client id of a Keycloak client with service account (client credentials), e.g. an agent or the client `slm-service-<instance id>` of a device | personal subject `/users/<id of its service account>` |
| `GROUP` | full path of a Keycloak group, e.g. `/userGroups/team-a` | the group path |

A personal subject `/users/<id>` matches the subject (claim `sub`) of the access token. Service accounts therefore need
no group membership to get access to an instance. A group matches the claim `groups` of the token.

## In the UI

Open the details of a service instance (**Services > Services**, click the instance) and expand **Access**. The table
lists every subject with its level. Owners can change a level, remove a subject, or add one with type, name and level.

## Via API

All endpoints are below `/service-management/services/instances/{serviceInstanceId}/access`.

| Method | Description |
|---|---|
| `GET` | Who has access, one entry per subject with its highest level (`subject`, `subjectType`, `accessLevel`, `displayName`). Needs read access. |
| `PUT` | Give a subject exactly the given level (also lower than before): `{"subjectType": "CLIENT", "subject": "edge-guard", "accessLevel": "READ"}`. Needs owner access. `400` if the subject does not exist or the client has no service account. |
| `DELETE` | Remove the access of a subject: `?subject=/users/<id>` (the `subject` as listed by `GET`). Needs owner access. `404` if the subject has no own entry for the instance. |

An instance always keeps at least one owner: downgrading or removing the last owner is rejected with `409`. Without
owner access the instance is reported as not found (`404`), like for other operations on instances one may not access.

```sh
curl --request PUT \
  --url https://<host>/service-management/services/instances/<serviceInstanceId>/access \
  --header 'Authorization: Bearer <access_token>' \
  --header 'Content-Type: application/json' \
  --data '{"subjectType": "CLIENT", "subject": "my-agent", "accessLevel": "OPERATE"}'
```

Every change is recorded in the change log of the instance with the action `ACCESS_CHANGED` (details: `subject`,
`from`, `to`, `via`). The action is reserved for the SLM: external writers cannot append it.

A change takes effect with the next request of the subject, no new token is needed (unlike group memberships).
