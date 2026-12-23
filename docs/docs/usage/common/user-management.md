# User Management

SLM uses [Keycloak](https://www.keycloak.org/) (realm `fabos`) as identity provider. A user, however, is more than a
Keycloak account: SLM also creates a personal group `/users/<user-id>` for each user and mirrors it as a Vault group
and a Consul ACL role. Devices, clusters and service instances of the user are bound to this group by access control
policies in the databases of Resource Management and Service Management; credentials and other secrets by Vault
policies of the group.

![User management overview](/img/model/User-Management_Overview.svg)

::: warning Always create users via SLM
Users that are only created in Keycloak lack the personal group and its Vault and Consul configuration and cannot work
with SLM. Always use the
**Admin → Users and roles** page of the UI or the Platform Management API.
:::

## Roles

| Realm role | Grants |
|---|---|
| `slm-user` | Use SLM (devices, catalog, own credentials). Every user created via SLM has it, as well as `basyx-write` (write access to the AAS APIs). |
| `slm-operator` | Start jobs on devices: deploy, update and undeploy services, install capabilities, see [Who may start jobs](/docs/usage/resource-management/job-permissions). |
| `slm-approver` | Approve [change requests](/docs/usage/service-management/change-requests) (default approver role of the risk classes). |
| `slm-admin` | The **Admin** section: components, service categories and vendors, capabilities, profilers, production windows, Ansible Service, change management, users and roles; access to all objects. Administrators also need `slm-operator` to start jobs. |
| `slm-agent` | Marks an AI agent or automation: may propose change requests, but never start jobs or approve. |
| `slm-device` | Marks a device or edge guard: may report audit events, but never start jobs or approve. |

Roles are never assigned automatically. An administrator assigns them when the user is created or later. Users created
directly in Keycloak have no SLM role.

- `slm-agent` and `slm-device` cannot be combined with `slm-admin` or `slm-approver`. For users with one of them,
  `slm-operator` has no effect.
- Administrators cannot revoke their own `slm-admin` role, and the last administrator keeps it.
- Revoking a role ends the sessions of the user. Access tokens that were already issued keep the role until they expire
  (15 minutes by default).
- Other realm roles, e.g. an approver role `shift-lead` of a risk class, become assignable with the setting
  `user-management.additional-assignable-roles` of the Platform Management (environment variable
  `USERMANAGEMENT_ADDITIONALASSIGNABLEROLES`, comma separated). The role has to exist in Keycloak.

Users who are assigned as **developer** of a service vendor additionally see **Manage offerings** in the menu and can manage
that vendor's offerings. Administrators can manage the offerings of every vendor.

## Manage users in the UI

::: info GO TO
Admin > Users and roles
:::

Administrators can list users with their roles, create users, change their roles (**Edit roles** in the row of the user)
and delete users. To delete users, select them and click **Delete … users**.

## Manage users via API

The Platform Management API offers the following endpoints. All of them require the `slm-admin` role or an
[API key](/docs/usage/common/api#api-key), except for the endpoints for roles: only administrators can use them, not an
API key; agents, devices and service accounts cannot change roles.

| Method | Path | Description |
|---|---|---|
| `GET` | `/users` | List users |
| `POST` | `/users` | Create a user |
| `POST` | `/users/{username}/admin` | Grant admin rights |
| `GET` | `/users/assignable-roles` | List the roles that can be assigned (no API key) |
| `GET` | `/users/{username}/roles` | Get the assignable roles of a user (no API key) |
| `PUT` | `/users/{username}/roles` | Set the roles of a user (no API key) |
| `DELETE` | `/users/{username}` | Delete a user and their credentials; rejected with `409` for the last admin and as long as the user owns devices, clusters or service instances |

Base URL: `https://<host>/platform-management`

### Create a user

```sh
curl --request POST \
  --url https://<host>/platform-management/users \
  --header 'Authorization: Bearer <access_token>' \
  --header 'Content-Type: application/json' \
  --data '{
    "username": "max.mustermann",
    "firstName": "Max",
    "lastName": "Mustermann",
    "password": "ChangeMe123!",
    "isPasswordTemporary": true,
    "email": "max.mustermann@example.org",
    "isAdmin": false,
    "roles": ["slm-operator"]
  }'
```

If `isPasswordTemporary` is `true`, the user has to change the password on the next login.

### Set the roles of a user

The request contains all roles the user has afterwards; assignable roles that are not listed are revoked.

```sh
curl --request PUT \
  --url https://<host>/platform-management/users/max.mustermann/roles \
  --header 'Authorization: Bearer <access_token>' \
  --header 'Content-Type: application/json' \
  --data '{"roles": ["slm-operator", "slm-approver"]}'
```

### Delete a user

```sh
curl --request DELETE \
  --url https://<host>/platform-management/users/max.mustermann \
  --header 'Authorization: Bearer <access_token>'
```

A user who still owns devices, clusters or service instances is not deleted (`409`, the message lists what is left):
nobody but an administrator could use or remove them afterwards. Delete the objects first. The credentials of the user
are deleted with the user. If another service cannot be asked, nothing is deleted (`503`).

### Users created during installation

The installer creates the users listed in the `USERS` key of the [configuration](/docs/operations/configuration)
(default: `fabos` / `password`, admin). Add your own users there to have them available right after installation.

The Swagger UI of the Platform Management (`https://<host>/platform-management/swagger-ui/index.html`) can be used to
explore and test the endpoints.

## Shared user groups (teams)

Besides the personal groups, objects can be owned by a shared group `/userGroups/<name>`, e.g. a team or the
service account of an autonomous agent together with the people it works for. All members of the group see and use the
objects of the group. Like the personal groups, a shared group needs a Vault group with a JWT alias of the same path;
the Platform Management creates both. Groups created only in Keycloak cannot own objects: creating a device with such a
group as owner (`fullPathOwnerGroupId`) is rejected with `422`.

| Method | Path | Description |
|---|---|---|
| `GET` | `/user-groups` | List the shared groups with their members |
| `POST` | `/user-groups` | Create a group (`{"name": "team-a", "description": "..."}`); idempotent, also completes a group that exists only in Keycloak |
| `DELETE` | `/user-groups/{name}` | Delete a group; rejected with `409` as long as it owns objects |
| `PUT` | `/user-groups/{name}/members/{username}` | Add a user, or the service account of a client (`service-account-<client id>`) |
| `DELETE` | `/user-groups/{name}/members/{username}` | Remove a member |

In the UI, administrators manage the groups under **Admin → Users and roles → Groups**: create a group, add or
remove members (users or `service-account-<client id>`), and delete a group. If a group still owns objects, the
dialog shows the reason and the group is kept. Users who belong to shared groups can choose the owner (personal group
or one of their shared groups) when they add a device, create a credential or onboard discovered devices.

Group names consist of lower case letters, digits and `-` (at most 63 characters). The full path
`/userGroups/<name>` is the owner group of objects. All endpoints require the `slm-admin` role or an
[API key](/docs/usage/common/api#api-key).

```sh
curl --request POST \
  --url https://<host>/platform-management/user-groups \
  --header 'Authorization: Bearer <access_token>' \
  --header 'Content-Type: application/json' \
  --data '{"name": "team-a", "description": "Team A"}'

curl --request PUT \
  --url https://<host>/platform-management/user-groups/team-a/members/max.mustermann \
  --header 'Authorization: Bearer <access_token>'
```

A group is only deleted when it no longer owns anything: no devices, clusters, capabilities, remote accesses or
service instances, and no credentials or additional Vault policies. Otherwise a new group with the same name would inherit
the access to these objects. Delete the objects first. Membership changes take effect with the next token of the
member (at the latest after the access token lifespan of the realm).

## Secrets of a group

The secrets of everything a group owns, whether a personal or a shared one, are stored in Vault below the id of its
Vault group:

| Secret | Path in Vault |
|---|---|
| Credential | `credentials/<groupId>/<credentialId>` |
| Secret parameters of a capability | `capabilities/<groupId>/<capabilityServiceId>` |
| Secrets of a device | `resources/<groupId>/devices/<deviceId>/<name>` |
| Secrets of a cluster, e.g. the kubeconfig | `resources/<groupId>/clusters/<clusterId>` |

One policy per group, `owner-group_<groupId>`, lets the members read these paths (and write those of clusters). The
Platform Management creates it together with the group. `POST /user-groups` for an existing group restores a missing
policy.
