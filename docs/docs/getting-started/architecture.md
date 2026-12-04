# Architecture

SLM is a set of Spring Boot microservices with a Vue web UI, combined with proven open-source infrastructure
components. All components run as Docker containers on one host and are reachable through a single reverse proxy.

![Architecture](/img/figures/architecture.svg)

## SLM components

| Component | Responsibilities |
|---|---|
| **UI** | Web based self-service portal (Vue 3, Vuetify). |
| **Resource Management** | Devices, remote access, locations, device types, capabilities and their installation, clusters, discovery, firmware updates, profilers, Excel import, AAS of devices, list of known AAS submodel templates. |
| **Service Management** | Service vendors, categories, offerings and versions, Git synchronization of offerings, matching of requirements, orders and service instances, AAS of offering versions. |
| **Platform Management** | Users (provisioning to Keycloak, Consul and Vault) and credentials. |
| **Notification Service** | Notifications for users about jobs, resources and services; pushes them to the UI via WebSocket. Also listens to AAS change events from the MQTT broker. |
| **Information Service** | Enriches the digital twin of new devices with submodels from an external *Information Receiving Service* (IRS). |
| **Ansible Service** | Executes the Ansible playbooks of capabilities, profilers and service deployments as container jobs, see [below](#ansible-service-job-execution). |
| **Init containers** | `resource-management-init` and `service-management-init` import default capabilities, profilers and service offerings on startup. |

Each backend service has its own MariaDB database (schema managed by JPA) and offers a REST API with OpenAPI
documentation, see [API](/docs/usage/common/api). The application data – devices, remote access, installed
capabilities, clusters, service instances, jobs – and the access control policies are stored in these databases.

## Infrastructure components

| Component | Used as | Responsibilities |
|---|---|---|
| [Traefik](https://traefik.io/traefik/) | Reverse proxy | Single HTTPS entry point, routing based on Consul service catalog, TLS termination. |
| [Keycloak](https://www.keycloak.org) | Identity and access management | Login (OpenID Connect), users, groups, realm roles `slm-user` / `slm-admin`. |
| [Consul](https://www.consul.io) | Service discovery and configuration | Registry of backend services (with health checks, used by Traefik for routing), key/value store for the runtime configuration of the services, scrape targets of monitored devices for Prometheus. |
| [Vault](https://www.vaultproject.io) | Secret store and PKI | Credentials, connection parameters, per-device certificates, SLM root and intermediate CA. |
| [Docker socket proxy](https://github.com/Tecnativa/docker-socket-proxy) | Docker access | Restricted access to the Docker daemon for the Ansible Service (containers and images only), no published port. |
| [RabbitMQ](https://www.rabbitmq.com) | Message broker | Asynchronous events between the backend services. |
| [Eclipse BaSyx](https://eclipse.dev/basyx/) | AAS infrastructure | AAS registry, submodel registry, discovery, AAS environment (repositories), AAS web UI, MQTT broker for AAS events (MongoDB as storage). |
| [SILO](https://github.com/pgsty/silo) | Object storage | S3 compatible object storage (community-maintained fork of MinIO, container `minio`), e.g. for firmware update files. |
| [Prometheus](https://prometheus.io) | Monitoring | Metrics of devices, exposed as AAS submodels by the SLM monitoring bridge. |
| Grafana, IRS | Optional | Dashboards; Information Receiving Service for device information. |

### Ansible Service (job execution)
As `Configuration Manager` the `Ansible Service` is used, a custom implementation which replaces AWX. It runs Ansible playbooks as short-lived jobs and provides the following functionalities:
* Setup of Deployment Capabilites
* Deployment of services
* Execution of every playbook run as a container job (`ansible-runner`) in a per-capability execution environment image
* Resolving of the job context (target hosts and credentials, capability secrets, secret variables) for the calling user or service
* Job API with status, events, recap and live logs (Server-Sent Events), cancel, and job events via RabbitMQ

How it works:
* Resource Management and Service Management create jobs via the REST API of the Ansible Service (`/ansible-service`, port `9030`). The Ansible Service accepts job requests only from Resource Management and Service Management (allowed `issuer` / `client_id` pairs, see [Ansible Service](/docs/operations/ansible-service#callers-and-tokens)) and validates the audience `ansible-service` in the token.
* For each job the playbook repository is fetched at the requested `ref`, a private data directory (inventory, extravars, SSH keys) is generated and `ansible-runner run` is started in a Docker container. The containers are started through a Docker socket proxy in the dedicated network `slm-jobs`.
* Jobs install nothing at start: a capability that needs collections, roles or Python packages has its own image `ghcr.io/eclipse-slm/ansible-ee-<name>:<capability tag>` (built in its repository); others run in the base image. See [Playbook authors](/docs/development/playbook-migration).
* Results of a playbook are returned only via `set_stats` (artifact data) and are published as job events. Secrets returned by a playbook are written to Vault by the service and never stored in job data, events or logs.
* The service is stateful (running containers are reattached after a restart) and must run as **exactly one replica**.

![Architecture of the Ansible Service](/img/figures/development/ansible-service-architecture.png)

The diagram source is available as [draw.io file](https://github.com/eclipse-slm/slm/blob/main/ansible_service/docs/diagrams/architecture.drawio) and [SVG](/img/figures/development/ansible-service-architecture.svg). The module documentation with the job lifecycle, the sequence of a job, the security model, the workspace layout and the configuration reference is the [README of the ansible_service](https://github.com/eclipse-slm/slm/blob/main/ansible_service/README.md).

## Communication

```text
                    Browser / API clients
                             │ HTTPS
                             ▼
                      Traefik (:443) ──── /auth ───▶ Keycloak
                             │
     ┌───────────────┬───────┴───────────┬─────────────────────┐
     ▼               ▼                   ▼                     ▼
    UI     Resource Management ◀─REST─ Service Management   Platform Management
                 │   │                   │ events
                 │   ├── events ──▶ RabbitMQ ◀┘
                 │   │                 └──▶ Notification / Information Service
                 │   └──▶ Ansible Service ── job containers ── SSH / WinRM ──▶ Devices
                 └──▶ Consul · Vault · BaSyx · SILO
```

- **Synchronous:** the UI and external clients call the REST APIs through Traefik with a Keycloak access token.
  Service Management calls Resource Management, for example to find deployment targets.
- **Asynchronous:** Resource Management and Service Management publish events (`resource.CREATED`,
  `capability-job.CHANGED`, `instance.UPDATED`, …) to RabbitMQ topic exchanges. The Notification Service and the
  Information Service consume them.
- **Execution:** changes on devices are always executed as jobs of the Ansible Service. Every job runs in its own
  container (network `slm-jobs`) that connects to the devices via the configured remote access. Job results are
  published as events to RabbitMQ.

## Security

- **Authentication:** OpenID Connect via Keycloak for users; API keys (`X-API-KEY` header) for automation.
- **Authorization:** realm roles (`slm-user`, `slm-admin`) for functions. Every user has a personal group; ownership of
  devices, clusters and service instances is enforced through access control policies for these groups in the
  databases of Resource Management and Service Management, access to secrets through Vault policies of the groups.
  Administrators (`slm-admin`) can access all objects.
- **Transport:** HTTPS with certificates from SLM's own PKI, see [HTTPS and certificates](/docs/operations/https-and-certificates).

## Data model

![SLM data model](/img/model/slm-data-model.svg)

Further design models (state machines, credential management, user management) are collected in
[Design models](/docs/development/design-models).
