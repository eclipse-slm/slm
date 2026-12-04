# Project Structure

SLM is a Maven multi-module project (`groupId` `org.eclipse.slm`). Backend services are written in Java and Kotlin with
Spring Boot; the UI is a Vue 3 application.

## Repository layout

```text
slm/
├── common/                  # shared libraries used by all services
├── platform_management/     # users and credentials
├── resource_management/     # devices, capabilities, discovery, firmware, profilers
├── service_management/      # service offerings, orders, deployments
├── notification_service/    # notifications (REST + WebSocket)
├── information_service/     # enrichment of device twins from the IRS
├── ansible_service/         # job execution of Ansible playbooks, execution environment images (ee/)
├── ui/                      # Vue 3 / Vuetify web UI (also published as npm package @eclipse-slm/ui)
├── stack/                   # container images of the stack, installer, config exporter
├── tests/                   # end-to-end tests against a running instance (profile e2e-tests)
├── docs/                    # this documentation (VitePress)
├── ci/                      # Maven settings used in CI
├── .github/workflows/       # CI/CD pipelines
└── .helm/                   # experimental Helm chart (unmaintained)
```

## Module conventions

Each service follows the same structure:

```text
<service>/
├── <service>.common/                 # (optional) shared API/implementation parts of the service
├── <service>.model/                  # (optional) domain model
├── <service>.persistence.*/          # (optional) JPA persistence (MariaDB)
├── <service>.features/
│   └── <service>.features.<feature>/
│       ├── ...<feature>.api/          # interfaces, DTOs, REST API definitions
│       └── ...<feature>.impl/         # implementation
└── <service>.service/
    ├── <service>.service.app/         # Spring Boot application (packaged as container image)
    ├── <service>.service.client/      # generated OpenAPI spec (api-docs-for-ui.yaml) used to generate clients
    └── <service>.service.initializer/ # (optional) init container that imports default content
```

Not every service uses every module type. Resource Management, for example, organizes its features
(`capabilities`, `device-integration.*`, `importer`, `metrics`, `profiler`) without the api/impl split.

## Shared libraries (`common/`)

| Module | Purpose |
|---|---|
| `common.access` | DB-based access control policies (owner groups of devices, clusters, service instances) |
| `common.parent` | Parent POMs for libraries and services, shared Spring configuration (security, API key filter, …) |
| `common.model` | Shared domain model, e.g. deployment types |
| `common.consul`, `common.vault`, `common.keycloak`, `common.minio` | Clients for the infrastructure components (`common.minio` for the S3 object storage SILO), incl. Testcontainers support for tests |
| `common.credentials` | Credential model used by all services |
| `common.messaging` | RabbitMQ events and exchanges |
| `common.database` | Database support |
| `common.driver` | gRPC/protobuf definitions for device drivers (discovery, firmware update) |
| `common.restclient`, `common.restserver` | REST client and server support |
| `common.utils` | Utilities |
| `common.openapi-spec-test-support` | Support for generating OpenAPI specifications in tests |

## Container images

The Maven build creates container images for all services (unless `-Ddocker.image.skip=true` is set):

```text
ghcr.io/eclipse-slm/slm/<image>:<version>
```

with `<image>` one of `ui`, `platform-management`, `resource-management`, `resource-management-init`,
`service-management`, `service-management-init`, `notification-service`, `information-service`, `ansible-service`.
Images of the infrastructure components (Keycloak, Consul, Vault, Traefik, …) and of the installer are built from
`stack/build`. The execution environment base image `ghcr.io/eclipse-slm/ansible-ee-base` is built from
`ansible_service/ee/base` and has its own version; the execution environment images of capabilities and profilers are
built in their own repositories.
