# Ansible Service

The **Ansible Service** executes the Ansible playbooks of capabilities, profilers and service deployments as
short-lived container jobs (it replaces AWX, which was used up to SLM 1.4). Resource Management and Service Management
create the jobs; the service resolves the job context (targets, credentials, secrets), starts `ansible-runner` in a
container and reports status, events and logs. For the overall picture see
[Architecture](/docs/getting-started/architecture#ansible-service-job-execution), for the contract between platform and
playbook see [Playbook authors](/docs/development/playbook-migration).

The installer sets the service up together with

- its own MariaDB database (`ansible-service-database`),
- a **Docker socket proxy** (`docker-socket-proxy`) and
- the Docker network `slm-jobs`, in which the job containers run.

The REST API is available under `https://<host>{{ $slm.basePaths.ansibleService }}` (port
`{{ $slm.ports.ansibleService }}`), Swagger UI under
`https://<host>{{ $slm.basePaths.ansibleService }}/swagger-ui/index.html`, see [API](/docs/usage/common/api#ansible-service).

## Operating notes

**Single replica**
: Run exactly one instance. The service is stateful: it keeps the job queue and the running job containers in memory
  and reattaches to running containers after a restart. Jobs that were waiting for a free slot during a restart fail
  with `SERVICE_RESTARTED` and have to be started again.

**Docker access**
: The service never mounts the Docker socket. It talks to the `docker-socket-proxy` (internal network, no published
  port), which only allows containers, images and `POST` requests. Log streams and container waits stay open as long as
  a job runs, therefore the proxy timeouts are raised to 6 hours (`ANSIBLE_SERVICE.DOCKER.SOCKET_PROXY_TIMEOUT`).
  Job containers must be able to reach the managed devices from the network `slm-jobs`.

**Docker log driver**
: Job containers use the `json-file` log driver without rotation, because a reattach replays the complete output. Do not
  configure `max-size` / `max-file` for the default `json-file` driver in the Docker daemon.

**Repository cache**
: The playbook repositories are cached as bare Git repositories in the volume `ansible-service-repo-cache`
  (`ansible-service.jobs.repo-cache-dir`). The cache is fetched for every job, can be deleted at any time and is never
  cleaned up automatically.

**Health**
: `https://<host>{{ $slm.basePaths.ansibleService }}/actuator/health`; the service registers itself in Consul like the
  other backend services. Its log: `docker logs eclipse-slm-ansible-service-1`.

## Execution environment images

Jobs install nothing at start. A capability or profiler runs in its own image
`ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>` (the `image` of its actions, built in its repository with the same tag as
the playbook `ref`). Actions without `image` run in the default image
`ghcr.io/eclipse-slm/slm-ansible-service/ee-base:2.22-1` (`ansible-service.jobs.default-image`). The base image has its own version
(`ee/base/VERSION` in [slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service), where the service and the base image are built), independent of
the SLM version.

The images are pulled by the Docker host on the first job that needs them. Only images that match
`ansible-service.jobs.allowed-image-prefixes` (default `ghcr.io/eclipse-slm/`) may be used.

::: tip Installations without internet access
Provide the execution environment images in a registry that the Docker host can reach and allow its prefix in
`ansible-service.jobs.allowed-image-prefixes`. The playbook repositories must also be reachable, see
[Installations without internet access](/docs/usage/resource-management/capabilities#installations-without-internet-access).
:::

Admins can check which images are present, which are in use and pull an image in advance on the page
**Admin → Ansible service → Execution environments**.

### Private registries

Images below `ansible-service.jobs.allowed-image-prefixes` are pulled anonymously. For an image of a private registry
(for example the execution environment of a closed-source capability) an admin registers the credentials at runtime. A
capability with an image of a new registry therefore needs neither a configuration change nor a restart of the service:

```http
PUT /ansible-service/admin/registries
{"prefix": "ghcr.io/my-org/", "username": "ci-user", "password": "<token with read access to the packages>"}
```

- The `prefix` is a namespace ending with `/` or a repository, with the host and at least one path segment (a bare
  host is rejected). Docker Hub images need the full name, e.g. `docker.io/my-org/`.
- A registered prefix **also allows** its images (for jobs and for `POST /admin/images/pull`); removing the registry
  withdraws that again. Registering is an admin decision with the same weight as extending `allowed-image-prefixes`.
- The longest matching prefix supplies the credentials of a pull. Images without a matching prefix are pulled anonymously.
- `GET /admin/registries` lists the prefixes and user names, never the passwords. `DELETE /admin/registries?prefix=...`
  removes an entry. The passwords are stored in the Vault engine `registries` (`ansible-service.registries.engine`).
- The three endpoints accept the token of an admin (`slm-admin`) and also the API key of the service (`X-API-KEY`,
  `security.api-key-auth`), so that an installer can register registries without a user. The API key
  opens only these endpoints; the other admin endpoints still need an admin token.
- An image that is already present on the Docker host is not pulled again, so changing a registry does not affect
  installations that already run.

An installer that uses capabilities with execution environment images from a private registry registers that registry
this way before it creates the capabilities.

## Callers and tokens

Only Resource Management and Service Management may create jobs. A job request carries two tokens of the same Keycloak
realm: the token of the user (whose rights are used and who owns the job) and the service account token of the calling
service (header `X-Slm-Service-Authorization`). The service account token must

- contain the audience `ansible-service` (audience mapper of the Keycloak clients `resource_management` and
  `service_management`, set up by the installer),
- be issued by an issuer from `ansible-service.security.allowed-issuers`. The installer sets it to
  `https://<SLM_HOSTNAME>/auth/realms/fabos` (without port if Traefik listens on 443). The `iss` claim is compared
  literally, so use exactly the `SLM_HOSTNAME` of the installation (lowercase).

Users see their own jobs; users with the role `slm-admin` see all jobs of their realm. Further tenant realms can be
allowed with `ANSIBLE_SERVICE.ADDITIONAL_ISSUERS` in the installer configuration.

## Vault

The service logs in to Vault with the AppRole `ansible-service`. User jobs read secrets (host credentials, secret
references of the actions) with the Vault login of the calling user, so the user must have access to them. Secrets
returned by a playbook (`slm_secret_outputs`) are written by the service to the path given as `secretOutputPath`
(e.g. `resources/<groupId>/clusters/<clusterId>`), which must lie below one of `ansible-service.security.secret-output-prefixes` (default
`resources`). Secrets are masked (`********`) in logs, events and artifact data.

## Job log retention

Jobs are **never deleted**: status, timestamps, resources, artifact data, recap and events stay as job history. The
**log** takes most of the storage and is removed by the log retention: once a job is in a final state (`SUCCESSFUL`,
`FAILED`, `CANCELED`, `TIMED_OUT`) for longer than `ansible-service.jobs.log-retention.max-age` (default 90 days), a
nightly cleanup deletes its log and clears the output of its events. The job is marked with `logsPurgedAt` and
`logRetentionDays`, so the API and the UI show that the log was removed instead of an empty log.

| Property | Default | Description |
|---|---|---|
| `ansible-service.jobs.log-retention.max-age` | `90d` | Age after which the log of a finished job is removed (plain numbers are days, e.g. `30`, `30d`, `12h`, `P30D`). `0` or empty disables the cleanup. |
| `ansible-service.jobs.log-retention.cleanup-cron` | `0 45 3 * * *` | Schedule of the cleanup (`-` disables the schedule). |

## Configuration

The installer writes the configuration to the Consul key/value store (`config/ansible-service/data`). Settings can
also be passed as environment variables via `ANSIBLE_SERVICE.ADDITIONAL_ENVIRONMENT`, see
[Configuration](/docs/operations/configuration). Important properties:

| Property / variable | Default | Description |
|---|---|---|
| `server.port` | `9030` | Port (context path `/ansible-service`) |
| `SLM_HOSTNAME` | – | Builds the default allowed issuer `https://<SLM_HOSTNAME>/auth/realms/fabos` and `slm.platform.hostname` |
| `ansible-service.security.allowed-issuers` | `https://<SLM_HOSTNAME>/auth/realms/fabos` | Issuers (one per tenant realm) of accepted callers |
| `ansible-service.security.allowed-client-ids` | `resource_management`, `service_management` | Client ids allowed for every issuer (explicit pairs: `allowed-callers`) |
| `ansible-service.security.audience` | `ansible-service` | Required token audience |
| `ansible-service.security.admin-role` | `slm-admin` | Role that may read all jobs of its realm |
| `ansible-service.security.secret-output-prefixes` | `resources` | Vault locations a job may write its secret outputs to (empty: disabled) |
| `ansible-service.jobs.parallelism` | `10` | Concurrently running job containers |
| `ansible-service.jobs.max-queued` | `100` | Jobs waiting for a free slot |
| `ansible-service.jobs.default-timeout-minutes` / `max-timeout-minutes` | `20` / `240` | Job timeout |
| `ansible-service.jobs.default-cpus` / `default-memory-mb` | `1.0` / `1024` | Resource limits of a job container (maximum `max-cpus` `4.0` / `max-memory-mb` `8192`) |
| `ansible-service.jobs.default-image` | `ghcr.io/eclipse-slm/slm-ansible-service/ee-base:2.22-1` | Image for actions without `image` |
| `ansible-service.jobs.allowed-image-prefixes` | `ghcr.io/eclipse-slm/` | Allowed job images |
| `ansible-service.jobs.log-retention.*` | see [above](#job-log-retention) | Job log retention |
| `ansible-service.docker.host` / `job-network` | `tcp://docker-socket-proxy:2375` / `slm-jobs` | Docker access |
| `ansible-service.platform.*` | from `SLM_HOSTNAME` and `ANSIBLE_SERVICE_PLATFORM_*` | Public platform information handed to playbooks as `slm.platform` |

The complete reference is the
[README of slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service/blob/main/README.md).

## Notes for a fresh installation

- AWX is no longer part of the stack, there is nothing to configure for it and no migration path is provided.
  Installations start with an empty job history.
- The capabilities are registered by the Resource Management initializer from `init/capabilities.json`, which
  references the capability repositories on GitHub by tag (retried every 10 minutes until all are imported). Profilers
  are registered the same way from `init/profiler.json`, see [Profiler](/docs/usage/resource-management/profiler).
- Capabilities of SLM 1.4 and older (AWX) must be migrated to the playbook contract, see
  [Playbook authors](/docs/development/playbook-migration).
