# Project Structure

SLM is a Maven multi-module project (`groupId` `org.eclipse.slm`). Backend services are written in Java and Kotlin with
Spring Boot; the UI is a Vue 3 application.

## Repository layout

```text
slm/
├── platform_management/     # users and credentials
├── resource_management/     # devices, capabilities, discovery, firmware, profilers
├── service_management/      # service offerings, orders, deployments
├── notification_service/    # notifications (REST + WebSocket)
├── information_service/     # enrichment of device twins from the IRS
├── ui/                      # Vue 3 / Vuetify web UI (also published as npm package @eclipse-slm/ui)
├── docker/service/          # Dockerfile and start scripts of the service images
├── docs/                    # this documentation (VitePress)
├── ci/                      # Maven settings used in CI
└── .github/workflows/       # CI/CD pipelines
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
(`capabilities`, `device-capabilities`, `cluster-capabilities`, `device-integration.*`, `importer`, `metrics`,
`profiler`) without the api/impl split.

The capabilities are split into three modules, so that an application can leave out clusters:

| Module | Content |
|---|---|
| `capabilities` | Capability catalog (REST, import from Git), model and persistence of the capability services (`DeviceCapabilityService`, `ClusterCapabilityService`), service hosters for Service Management |
| `device-capabilities` | Capability jobs that install and remove capabilities on devices (state machine, Ansible actions, Prometheus targets, certificates), Vault secrets of device capabilities |
| `cluster-capabilities` | Clusters: REST API, create, scale and delete jobs |

`device-capabilities` and `cluster-capabilities` only depend on `capabilities`, not on each other. An application
without clusters leaves out the `cluster-capabilities` dependency (and its package in the scan lists of
`Application`).

### Extending the device list

A module that keeps its own values per device can make the device list sortable and filterable by them. It needs a table
with the primary key `resource_id` and a bean of type `ResourceQueryExtension` (module `resource_management.common`):

```java
@Bean
ResourceQueryExtension warrantyExtension() {
    return new ResourceQueryExtension("warranty", "device_warranty", Map.of("warrantyEnd", "warranty.end_date"),
            List.of(new ResourceQueryExtension.Filter("warranty",
                    "CASE WHEN warranty.end_date >= CURRENT_DATE THEN 'ACTIVE' WHEN warranty.end_date < CURRENT_DATE"
                            + " THEN 'EXPIRED' END", List.of("ACTIVE", "EXPIRED"))));
}
```

`GET /resources/query` then accepts `sort=warrantyEnd` and `filter=warranty:ACTIVE`; the facets, the ids and mass changes
by filter support the filter as well. Devices without a value come last in both directions. The access rules are not
affected. In the UI, `src/customization/devices.ts` declares the matching column and filter (see `ui/README.md`).

## Shared libraries (`common.*`)

The services build on the shared modules of [slm-common](https://github.com/eclipse-slm/slm-common), versioned
separately (property `slm.common.version` in the root POM):

| Module | Purpose |
|---|---|
| `common.access` | DB-based access control policies (owner groups of devices, clusters, service instances) |
| `common.parent` | Parent POMs for libraries and services, shared Spring configuration (security, API key filter, …) |
| `common.model` | Shared domain model, e.g. deployment types |
| `common.keycloak`, `common.minio` | Clients for the infrastructure components (`common.minio` for the S3 object storage SILO), incl. Testcontainers support for tests |
| `common.credentials` | Credential model used by all services |
| `common.messaging` | RabbitMQ events and exchanges |
| `common.database` | Database support |
| `common.restclient`, `common.restserver` | REST client and server support |
| `common.utils` | Utilities |
| `common.openapi-spec-test-support` | Support for generating OpenAPI specifications in tests |

## Related repositories

Not everything lives in this repository. The libraries and services below are built and versioned in their own
repositories of the [eclipse-slm](https://github.com/eclipse-slm) organization; the core consumes them as Maven
artifacts (snapshots from the Central snapshot repository) and as container images.

| Repository | Content | Versioning |
|---|---|---|
| [slm-common](https://github.com/eclipse-slm/slm-common) | Shared modules of the services (`org.eclipse.slm:common.*`, see above) | own, from 1.0.0 |
| [vault-client](https://github.com/eclipse-slm/vault-client) | Client for the Vault API of OpenBao (`org.eclipse.slm:vault.client`, `vault.model`, `vault.testing`) | own, from 1.0.0 |
| [consul-client](https://github.com/eclipse-slm/consul-client) | Consul client (`org.eclipse.slm:consul.client`, `consul.model`, `consul.testing`) | own, from 1.0.0 |
| [aas-sdk](https://github.com/eclipse-slm/aas-sdk) | AAS clients (`org.eclipse.slm:aas.*`) | own |
| [slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service) | Ansible Service, its REST API and client, base execution environment image | own |
| [slm-stack](https://github.com/eclipse-slm/slm-stack) | Images of the infrastructure components (Keycloak, Consul, OpenBao, Traefik, Prometheus, AAS broker, AAS GUI) | per image, follows upstream |
| [slm-installer](https://github.com/eclipse-slm/slm-installer) | Installer (API, UI), config exporter, system tests, staging deployment | defines an SLM release |
| [ansible-collection-slm](https://github.com/eclipse-slm/ansible-collection-slm) | Ansible collection the installer uses to deploy the stack | own |

Libraries never depend on the core. A change that spans repositories goes provider first (release or snapshot), then
consumer. The capability and profiler repositories (`slm-dc-*`, `slm-cc-*`, `slm-pr-*`) are described in
[Capabilities](/docs/usage/resource-management/capabilities).

## Container images

The Maven build creates container images for all services (unless `-Ddocker.image.skip=true` is set):

```text
ghcr.io/eclipse-slm/slm/<image>:<version>
```

with `<image>` one of `ui`, `platform-management`, `resource-management`, `resource-management-init`,
`service-management`, `service-management-init`, `notification-service`, `information-service`.
The other images are built in their own repositories: the infrastructure components (Keycloak, Consul, OpenBao, Traefik, …)
in [slm-stack](https://github.com/eclipse-slm/slm-stack), the installer and the config exporter in
[slm-installer](https://github.com/eclipse-slm/slm-installer), the Ansible service and the execution environment base
image in [slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service) (`ghcr.io/eclipse-slm/slm-ansible-service/*`,
own version); the execution environment images of capabilities and profilers are built in their own repositories.
