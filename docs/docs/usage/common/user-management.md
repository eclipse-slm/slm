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
**Admin → User Management** page of the UI or the Platform Management API.
:::

## Roles

| Realm role | Grants |
|---|---|
| `slm-user` | Use SLM (devices, catalog, orders, own credentials). |
| `slm-admin` | Additionally the **Admin** section: components, service categories and vendors, capabilities, profilers, user management. |

Users who are assigned as **developer** of a service vendor additionally see the **Service Vendor** section and can manage
that vendor's offerings.

## Manage users in the UI

::: info GO TO
Admin > User Management
:::

Administrators can list users with their role, create users (optionally as admin) and delete users.

## Manage users via API

The Platform Management API offers the following endpoints. All of them require the `slm-admin` role or an
[API key](/docs/usage/common/api#api-key).

| Method | Path | Description |
|---|---|---|
| `GET` | `/users` | List users |
| `POST` | `/users` | Create a user |
| `POST` | `/users/{username}/admin` | Grant admin rights |
| `DELETE` | `/users/{username}` | Delete a user (the last admin cannot be deleted) |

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
    "isAdmin": false
  }'
```

If `isPasswordTemporary` is `true`, the user has to change the password on the next login.

### Delete a user

```sh
curl --request DELETE \
  --url https://<host>/platform-management/users/max.mustermann \
  --header 'Authorization: Bearer <access_token>'
```

### Users created during installation

The installer creates the users listed in the `USERS` key of the [configuration](/docs/operations/configuration)
(default: `fabos` / `password`, admin). Add your own users there to have them available right after installation.

The Swagger UI of the Platform Management (`https://<host>/platform-management/swagger-ui/index.html`) can be used to
explore and test the endpoints.
