# Ports and Endpoints

All user-facing endpoints are served by the reverse proxy **Traefik** under `https://<SLM_HOSTNAME>/`. Requests on
port 80 are redirected to HTTPS. In addition, several components publish their port directly on the host – mainly for
administration and development.

Replace `<host>` with the `SLM_HOSTNAME` used during [installation](/docs/getting-started/installation).

## Via the reverse proxy (HTTPS, port 443)

| Path | Component |
|------|-----------|
| `/` | SLM web UI |
| `/auth` | Keycloak (identity and access management, realm `fabos`) |
| `{{ $slm.basePaths.platformManagement }}` | Platform Management |
| `{{ $slm.basePaths.resourceManagement }}` | Resource Management |
| `{{ $slm.basePaths.serviceManagement }}` | Service Management |
| `{{ $slm.basePaths.notificationService }}` | Notification Service |
| `{{ $slm.basePaths.informationService }}` | Information Service |
| `{{ $slm.basePaths.ansibleService }}` | Ansible Service (job execution) |
| `{{ $basyx.basePaths.discovery }}` | BaSyx AAS Discovery |
| `{{ $basyx.basePaths.shell_registry }}` | BaSyx AAS Registry |
| `{{ $basyx.basePaths.sm_registry }}` | BaSyx Submodel Registry |
| `{{ $basyx.basePaths.env }}` | BaSyx AAS Environment (AAS, submodel and concept description repositories) |
| `{{ $basyx.basePaths.gui }}` | BaSyx AAS Web UI |
| `/docs` | This documentation, in the version of the installation |
| `/grafana` | Grafana (optional) |
| `/irs` | Information Receiving Service (optional) |

The Consul UI is available under the host name `consul.<host>` (protected by a Keycloak login).

Every SLM backend service offers a Swagger UI under `https://<host>/<base-path>/swagger-ui/index.html`, see
[API](/docs/usage/common/api).

## Ports published on the host

| Port | Component | Notes |
|------|-----------|-------|
| 80, 443 | Traefik | HTTP is redirected to HTTPS |
| {{ $traefik.ports.dashboard }} | Traefik dashboard | |
| 8080 | Keycloak | prefer `https://<host>/auth` |
| {{ $consul.ports.http }} | Consul HTTP API and UI | ACLs enabled, token required |
| {{ $vault.ports.http }} | OpenBao (Vault API) | also serves the SLM root CA certificate |
| {{ $rabbitmq.ports.http }}, 5672 | RabbitMQ management UI, AMQP | |
| {{ $minio.ports.api }}, {{ $minio.ports.console }} | SILO S3 API, console | object storage (container `minio`) |
| {{ $prometheus.ports.http }} | Prometheus | |
| 9080 | Prometheus AAS bridge | `/monitoring/aas` |
| {{ $basyx.ports.env }} – {{ $basyx.ports.discovery }} | BaSyx environment, AAS registry, submodel registry, discovery | |
| 1884 | AAS MQTT broker | |
| {{ $slm.ports.platformManagement }}, {{ $slm.ports.notificationService }}, {{ $slm.ports.informationService }}, {{ $slm.ports.resourceManagement }}, {{ $slm.ports.serviceManagement }}, {{ $slm.ports.ansibleService }} | SLM backend services | direct access, used e.g. in development |
| 3300 – 3330 | MariaDB databases of the SLM services | used by the [development environment](/docs/development/development-environment) |

The Docker socket proxy (`docker-socket-proxy`) used by the Ansible Service publishes no port; it is only reachable in
an internal Docker network. The job containers of the Ansible Service run in the Docker network `slm-jobs` and must be
able to reach the managed devices.

::: warning Firewall
In a production setup only ports 80 and 443 need to be reachable by users. Restrict access to all other ports with a
firewall.
:::
