# Configuration

The installer is driven by a single configuration object called `ENV`. Its defaults are defined in the
[`env` role](https://github.com/eclipse-slm/ansible-collection-slm/blob/main/roles/env/defaults/main.yml) of the SLM
Ansible collection. During installation the defaults are merged with the following optional files from the
directory `/env` inside the installer container:

1. `env.custom.yml`
2. `env.override.yml`

The merged result is written to `<INSTALL_DIRECTORY>/env.yml`. That file is the best reference for what your instance is
actually running with.

## Providing an override file

Create a file `env.override.yml` that contains only the values you want to change, e.g.:

```yaml
---
SERVICE_MANAGEMENT:
  GIT_CHECK_INTERVAL_MINUTES: 60
GRAFANA:
  ENABLED: false
```

and mount it into the installer container (Docker installation method):

```sh
docker run ... \
  --volume $PWD/env.override.yml:/env/env.override.yml \
  ghcr.io/eclipse-slm/slm-installer/installer-api:$SLM_VERSION install
```

## Frequently used settings

### General

| Key | Default | Description |
|-----|---------|-------------|
| `PULL_DOCKER_IMAGES` | `always` | Pull policy for all images. |
| `LOGGING_MAX_FILE` / `LOGGING_MAX_SIZE` | `5` / `10m` | Docker log rotation for all containers. |
| `USERS` | user `fabos` | Users created during installation (`USERNAME`, `PASSWORD`, `IS_PASSWORD_TEMPORARY`, `FIRSTNAME`, `LASTNAME`, `EMAIL`, `IS_ADMIN`, `ROLES`: list of [assignable roles](/docs/usage/common/user-management#roles), default `slm-operator`). |
| `TRAEFIK.HTTP_PORT` / `TRAEFIK.HTTPS_PORT` | `80` / `443` | Ports of the reverse proxy. |
| `TRAEFIK.API_PORT` | `7071` | Port of the Traefik dashboard. |
| `ADDITIONAL_SERVICES` | `{}` | Additional Compose services that are deployed together with SLM. |

### Per component

Every SLM component (e.g. `PLATFORM_MANAGEMENT`, `RESOURCE_MANAGEMENT`, `SERVICE_MANAGEMENT`, `ANSIBLE_SERVICE`,
`NOTIFICATION_SERVICE`, `INFORMATION_SERVICE`, `UI`, `DOCS`) supports the following keys:

| Key | Description |
|-----|-------------|
| `<COMPONENT>.ENABLED` | Deploy the component (`true`/`false`). |
| `<COMPONENT>.IMAGE` | Container image, e.g. to test a feature branch image (`ghcr.io/eclipse-slm/slm/ui:feature-xyz`). |
| `<COMPONENT>.ADDITIONAL_ENVIRONMENT` | Additional environment variables (map), e.g. Spring Boot properties. |
| `<COMPONENT>.INIT.ENABLED` | Run the init container (Resource and Service Management only). |

Example: run a feature branch build of the UI:

```yaml
UI:
  IMAGE: "ghcr.io/eclipse-slm/slm/ui:feature-73-ui-add-profiler-admin-section"
```

### Documentation

`DOCS` deploys the documentation of the installed version (image `ghcr.io/eclipse-slm/slm/docs`), served at
`https://<host>/docs/`. The UI links to it from the app bar. With `DOCS.ENABLED: false` the container and the link are
left out.

### Service Management

| Key | Default | Description |
|-----|---------|-------------|
| `SERVICE_MANAGEMENT.INITIALIZATION_GIT_REPOS` | public [content repository](https://github.com/eclipse-slm/slm-service-catalog-content) | Comma separated Git repositories whose service offerings are imported at startup, see [Import](/docs/getting-started/import). Access tokens of private repositories as `${NAME}` placeholders from `SERVICE_MANAGEMENT.INIT.ADDITIONAL_ENVIRONMENT`, see [Private repositories](/docs/getting-started/import#private-repositories). |
| `SERVICE_MANAGEMENT.INITIALIZATION_LOCAL_DIRECTORIES` | – | Comma separated local directories to import service offerings from. |
| `SERVICE_MANAGEMENT.GIT_CHECK_INTERVAL_MINUTES` | `15` | Interval in which [Git-based service offerings](/docs/usage/service-management/service-offerings#git-based-service-offerings) are checked for new tags. |

### Ansible Service

| Key | Default | Description |
|-----|---------|-------------|
| `ANSIBLE_SERVICE.ADDITIONAL_ISSUERS` | `[]` | Keycloak realm URLs of further tenants whose services may create jobs. The realm of the installation is always allowed. |
| `ANSIBLE_SERVICE.SECRET_OUTPUT_PREFIXES` | `[resources]` | Vault locations a job may write its secret outputs to. |
| `ANSIBLE_SERVICE.DOCKER.SOCKET_PROXY_TIMEOUT` | `6h` | Timeouts of the Docker socket proxy; must exceed the longest job. |
| `ANSIBLE_SERVICE.DOCKER.JOB_NETWORK` | `slm-jobs` | Docker network of the job containers. |

See [Ansible Service](/docs/operations/ansible-service) for the Spring properties of the service.

### Optional components

| Key | Default | Description |
|-----|---------|-------------|
| `RESOURCE_MANAGEMENT.DRIVERS.ENABLED` | `false` | Deploy device drivers used for [discovery](/docs/usage/resource-management/discovery) and [firmware updates](/docs/usage/resource-management/firmware-update). Needs `COMPOSE_DEFINITION`, see [Drivers](#drivers). |
| `RESOURCE_MANAGEMENT.DRIVERS.COMPOSE_DEFINITION` | `{}` | Compose definition with the drivers as `services`. The installation fails if drivers are enabled and it has no service. |
| `GRAFANA.ENABLED` | `true` | Grafana dashboards under `https://<host>/grafana`. |
| `IRS.ENABLED` | `true` | Information Receiving Service under `https://<host>/irs`. |

### Drivers

The installer UI offers the [TCP/IP driver](https://github.com/eclipse-slm/driver-tcpip) as a feature in the group
**Device discovery**; it only asks for the networks to scan. Without the UI, or for other drivers, set both keys in
the override file:

```yaml
RESOURCE_MANAGEMENT:
  DRIVERS:
    ENABLED: true
    COMPOSE_DEFINITION:
      services:
        driver-tcpip:
          image: ghcr.io/eclipse-slm/driver-tcpip:1.0.0
          restart: unless-stopped
          networks:
            eclipse-slm_default:
              aliases:
                - driver-tcpip
          environment:
            SCAN_TARGETS: 192.168.1.0/24
            GRPC_SERVER_ENDPOINT_ADDRESS: driver-tcpip
            GRPC_REGISTRY_ADDRESS: driver-registry:50051
```

The installer adds the network `eclipse-slm_default` to the definition. All settings of the driver are described in its
[README](https://github.com/eclipse-slm/driver-tcpip#configuration).

## Runtime configuration of the backend services

At runtime the Spring Boot services read their configuration from the Consul key/value store (`config/<service>/data`).
Values written there by the installer (database passwords, API keys, Keycloak client secrets, …) are generated and
must not be changed manually. To override Spring properties, prefer `<COMPONENT>.ADDITIONAL_ENVIRONMENT` in the override
file, e.g. the Service Management property `git.service-offering-importer.updater-interval-minutes` becomes the
environment variable `GIT_SERVICEOFFERINGIMPORTER_UPDATERINTERVALMINUTES`.
