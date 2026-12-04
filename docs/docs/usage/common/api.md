---
permalink: /docs/usage/common/api/
---

# API
All components of the Service Lifecycle Management have a REST API. More details about the individual APIs are described below.

## Authentication
Protected API endpoints require authentication. Depending on the endpoint and component security configuration, one of the following authentication methods can be used:

- Bearer token via Keycloak
- API key via the `X-API-KEY` request header

### Authentication via bearer token (Keycloak)

To get an access token from Keycloak, the request below can be used. It will return a JSON containing a field `access_token`. This token can then be used for authenticated requests against the component APIs.
```sh
curl --request POST \
  --url http://<<your-slm-host>>:7080/auth/realms/fabos/protocol/openid-connect/token \
  --header 'Content-Type: application/x-www-form-urlencoded' \
  --data client_id=ui \
  --data grant_type=password \
  --data username=<<your-username>> \
  --data password=<<your-password>>
  ```

### Authentication via API key

Some endpoints can also be called using API key authentication. In this case, the API key must be sent in the `X-API-KEY` request header.

This is especially useful for:

- automation scripts
- bootstrapping scenarios
- service-to-service communication without interactive user login

Example:

```sh
curl --request GET \
  --url https://<<your-slm-host>>/platform-management/users/example-user \
  --header 'X-API-KEY: <<your-api-key>>'
```

Whether API key authentication is supported depends on the respective endpoint and component security configuration.

## External Components

### BaSyx Discovery

Version: {{ $basyx.version.shell_registry }} \
URL: `http://<<your-slm-host>>:{{ $basyx.ports.discovery }}{{ $basyx.basePaths.discovery }}`

### BaSyx Shell Registry

Version: {{ $basyx.version.shell_registry }} \
URL: `http://<<your-slm-host>>:{{ $basyx.ports.shell_registry }}{{ $basyx.basePaths.shell_registry }}`

### BaSyx Submodel Registry

Version: {{ $basyx.version.sm_registry }} \
URL: `http://<<your-slm-host>>:{{ $basyx.ports.sm_registry }}{{ $basyx.basePaths.sm_registry }}`

### BaSyx Environment

Version: {{ $basyx.version.env }} \
URL `http://<<your-slm-host>>:{{ $basyx.ports.env }}{{ $basyx.basePaths.env }}`

### BaSyx AAS GUI

Version: {{ $basyx.version.gui }} \
URL: `http://<<your-slm-host>>{{ $basyx.basePaths.gui }}`.

### Consul
Version: {{ $consul.version.full }} \
URL: `http://<<your-slm-host>>:{{ $consul.ports.http }}/v1` \
Further information on how to use des Consul REST API can be found in the <a :href="'https://www.consul.io/api-docs/' + $consul.version.api" target="_blank">API docs of Consul</a>.

### Keycloak
Version: {{ $keycloak.version.full }} \
URL `https://<<your-slm-host>>:{{ $keycloak.ports.https }}/auth` \
For configuration Keycloak has a Admin REST API, which is described <a :href="'https://www.keycloak.org/docs-api/' + $keycloak.version.api + '/rest-api/' " target="_blank">here</a>.

### SILO (S3 object storage)
Version: {{ $minio.version.full }} \
URL `https://<<your-slm-host>>:{{ $minio.ports.console }}` \
<a href="https://github.com/pgsty/silo" target="_blank">SILO</a> is a community-maintained fork of MinIO that keeps the MinIO S3 and admin APIs.

### Prometheus
Version: {{ $prometheus.version.full }} \
URL `https://<<your-slm-host>>:{{ $prometheus.ports.http }}` \

### RabbitMQ
Version: {{ $rabbitmq.version.full }} \
URL `https://<<your-slm-host>>:{{ $rabbitmq.ports.http }}` \

### Traefik
Version: {{ $traefik.version.full }} \
URL `https://<<your-slm-host>>:{{ $traefik.ports.dashboard }}`
### Vault
Version: {{ $vault.version.full }} \
The REST API of Vault is reachable under the following URL `http://<<your-slm-host>>:{{ $vault.ports.http }}/v1`. Further information on how to use des Consul REST API can be found in the <a :href="'https://www.vaultproject.io/api-docs/' + $vault.version.api" target="_blank">API docs of Vault</a>.

## SLM Components

### Catalog Service
URL: `http://<<your-slm-host>>:{{ $slm.ports.catalogService }}{{ $slm.basePaths.catalogService }}`

### Platform Management
URL: `http://<<your-slm-host>>/{{ $slm.basePaths.platformManagement }}`. \
API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.platformManagement }}/swagger-ui/index.html`. When requests are made via the Swagger UI, an Authorization is required via the "Authorize" button. If spring_oauth is used, it will redirect to the Keycloak login page.

### Notification Service
URL: `https://<<your-slm-host>>/{{ $slm.basePaths.notificationService }}` \
API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.notificationService }}/swagger-ui/index.html`. When requests are made via the Swagger UI, an Authorization is required via the "Authorize" button. If spring_oauth is used, it will redirect to the Keycloak login page.

### Ansible Service
URL: `https://<<your-slm-host>>/{{ $slm.basePaths.ansibleService }}` (port `{{ $slm.ports.ansibleService }}` inside the stack) \
The Ansible Service runs the Ansible playbooks of capabilities as container jobs. API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.ansibleService }}/swagger-ui/index.html`.

Jobs can only be **created** by Resource Management and Service Management (service account token with the audience `ansible-service` in the header `X-Slm-Service-Authorization`, together with the user's token); the Swagger UI is therefore mainly useful to **read** jobs: users see their own jobs, administrators (role `slm-admin`) the jobs of their realm.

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

### Resource Management
URL: `https://<<your-slm-host>>/{{ $slm.basePaths.resourceManagement }}` \
API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.resourceManagement }}/swagger-ui/index.html`. When requests are made via the Swagger UI, an Authorization is required via the "Authorize" button. If spring_oauth is used, it will redirect to the Keycloak login page.

### Service Management
URL: `https://<<your-slm-host>>/{{ $slm.basePaths.serviceManagement }}` \
API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.serviceManagement }}/swagger-ui/index.html`. When requests are made via the Swagger UI, an Authorization is required via the "Authorize" button. If spring_oauth is used, it will redirect to the Keycloak login page.

### Information Service
URL: `https://<<your-slm-host>>{{ $slm.basePaths.informationService }}` \
API documentation is available via Swagger `https://<<your-slm-host>>/{{ $slm.basePaths.informationService }}/swagger-ui/index.html`. When requests are made via the Swagger UI, an Authorization is required via the "Authorize" button. If spring_oauth is used, it will redirect to the Keycloak login page.
