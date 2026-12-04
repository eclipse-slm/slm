# API

Every SLM backend service offers a REST API. Everything the UI does can also be done via these APIs, which makes them
the basis for automation and integration.

## SLM services

| Service | Base URL | Main resources |
|---|---|---|
| Resource Management | `https://<host>{{ $slm.basePaths.resourceManagement }}` | `/resources`, `/resources/capabilities`, `/resources/clusters`, `/resources/discovery`, `/resources/profiler`, `/jobs`, `/importer`, `/aas/submodels/templates` |
| Service Management | `https://<host>{{ $slm.basePaths.serviceManagement }}` | `/services/offerings`, `/services/vendors`, `/services/instances`, `/variables` |
| Platform Management | `https://<host>{{ $slm.basePaths.platformManagement }}` | `/users`, `/credentials` |
| Notification Service | `https://<host>{{ $slm.basePaths.notificationService }}` | `/notifications`, WebSocket `/ws/notifications` |
| Ansible Service | `https://<host>{{ $slm.basePaths.ansibleService }}` | `/jobs` (see [below](#ansible-service)) |

### Ansible Service

The Ansible Service runs the Ansible playbooks of capabilities and profilers as container jobs.

Jobs can only be **created** by Resource Management and Service Management (service account token with the audience
`ansible-service` in the header `X-Slm-Service-Authorization`, together with the user's token). The API is therefore
mainly useful to **read** jobs: users see their own jobs, administrators (role `slm-admin`) the jobs of their realm.

| Endpoint | Description |
|---|---|
| `POST /jobs` | Create a job (callers: Resource Management, Service Management) |
| `GET /jobs?resourceId=&status=` | List jobs |
| `GET /jobs/{jobId}` | Job with status (`PENDING`, `PREPARING`, `RUNNING`, `SUCCESSFUL`, `FAILED`, `CANCELED`, `TIMED_OUT`), error code and artifact data |
| `GET /jobs/{jobId}/events` | Events of the playbook run |
| `GET /jobs/{jobId}/logs` | Log of the job |
| `GET /jobs/{jobId}/logs/stream` | Live log as Server-Sent Events (`log` and a final `status` event); needs a bearer token, so the browser `EventSource` cannot be used |
| `POST /jobs/{jobId}/cancel` | Cancel a job |

Job events are additionally published to the RabbitMQ exchange `ansible` (routing key prefix `ansible-job`).

### Interactive documentation (Swagger UI)

Each service publishes its OpenAPI description and a Swagger UI:

```text
https://<host>/<base-path>/swagger-ui/index.html
```

e.g. `https://<host>{{ $slm.basePaths.resourceManagement }}/swagger-ui/index.html`. To send requests from the Swagger UI,
click **Authorize** and log in with your SLM user.

## Authentication

Protected endpoints accept one of the following:

- a **bearer token** issued by Keycloak, or
- an **API key** in the `X-API-KEY` header (only for endpoints that explicitly allow it, see below).

### Bearer token (Keycloak)

Request a token from the realm `fabos` using the public client `ui`:

```sh
curl --request POST \
  --url https://<host>/auth/realms/fabos/protocol/openid-connect/token \
  --header 'Content-Type: application/x-www-form-urlencoded' \
  --data client_id=ui \
  --data grant_type=password \
  --data username=<username> \
  --data password=<password>
```

The response contains the field `access_token`. Send it with every request:

```sh
TOKEN=$(curl -s ... | jq -r .access_token)

curl --url https://<host>/resource-management/resources \
  --header "Authorization: Bearer $TOKEN"
```

Access tokens are short-lived. Request a new one (or use the `refresh_token`) when you receive `401 Unauthorized`.

::: tip Self-signed certificates
If your client does not trust the SLM root CA yet, `curl` fails with a certificate error. Trust the CA as described in
[HTTPS and certificates](/docs/operations/https-and-certificates) instead of using `--insecure`.
:::

### API key

Administrative endpoints – e.g. user management, adding capabilities or profilers – can also be called with an API key.
This is useful for automation scripts, bootstrapping and service-to-service communication:

```sh
curl --request GET \
  --url https://<host>/platform-management/users \
  --header 'X-API-KEY: <api-key>'
```

API key authentication is configured per service with the Spring properties `security.api-key-auth.enabled` and
`security.api-key-auth.value` (stored in the service configuration in Consul).

### Authorization

| Role / authority | Grants |
|---|---|
| authenticated user | Access to own devices, credentials, orders and service instances, the service catalog. |
| realm role `slm-user` / `slm-admin` | Endpoints restricted to SLM users / administrators (Admin section). |
| developer of a vendor | Create and edit the offerings of that vendor. |
| API key | Endpoints marked as *admin or API key*. |

## Infrastructure components

Some infrastructure components have their own APIs that can be useful for integration and debugging.

| Component | Version | URL | API documentation |
|---|---|---|---|
| BaSyx AAS Environment | {{ $basyx.version.env }} | `https://<host>{{ $basyx.basePaths.env }}` | [Eclipse BaSyx](https://wiki.basyx.org/) |
| BaSyx AAS Registry | {{ $basyx.version.shell_registry }} | `https://<host>{{ $basyx.basePaths.shell_registry }}` | [Eclipse BaSyx](https://wiki.basyx.org/) |
| BaSyx Submodel Registry | {{ $basyx.version.sm_registry }} | `https://<host>{{ $basyx.basePaths.sm_registry }}` | [Eclipse BaSyx](https://wiki.basyx.org/) |
| BaSyx AAS Discovery | {{ $basyx.version.discovery }} | `https://<host>{{ $basyx.basePaths.discovery }}` | [Eclipse BaSyx](https://wiki.basyx.org/) |
| BaSyx AAS Web UI | {{ $basyx.version.gui }} | `https://<host>{{ $basyx.basePaths.gui }}` | – |
| Keycloak | {{ $keycloak.version.full }} | `https://<host>/auth` | [Admin REST API](https://www.keycloak.org/documentation) |
| Consul | {{ $consul.version.full }} | `http://<host>:{{ $consul.ports.http }}/v1` | [Consul API](https://developer.hashicorp.com/consul/api-docs) |
| Vault | {{ $vault.version.full }} | `http://<host>:{{ $vault.ports.http }}/v1` | [Vault API](https://developer.hashicorp.com/vault/api-docs) |
| RabbitMQ | {{ $rabbitmq.version.full }} | `http://<host>:{{ $rabbitmq.ports.http }}` | [Management HTTP API](https://www.rabbitmq.com/docs/management#http-api) |
| Prometheus | {{ $prometheus.version.full }} | `http://<host>:{{ $prometheus.ports.http }}` | [Prometheus HTTP API](https://prometheus.io/docs/prometheus/latest/querying/api/) |
| SILO (S3 object storage, MinIO fork) | {{ $minio.version.full }} | `http://<host>:{{ $minio.ports.console }}` (console) | [SILO](https://github.com/pgsty/silo) |
| Traefik dashboard | {{ $traefik.version.full }} | `http://<host>:{{ $traefik.ports.dashboard }}` | [Traefik API](https://doc.traefik.io/traefik/operations/api/) |

::: warning
Consul, Vault and the other infrastructure components hold internal state of SLM. Changing data there directly
can bring SLM into an inconsistent state – prefer the SLM APIs.
:::
