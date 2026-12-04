# ansible_service

The `ansible_service` is the Configuration Manager of the Service Lifecycle Management (SLM). It replaces AWX: it runs
Ansible playbooks (capability install and uninstall, cluster create, scale and delete, service deploy, update and
undeploy) as short-lived **container jobs** (`ansible-runner`), resolves the job context (target hosts, credentials,
secrets) for the calling user, and reports results as REST resources, live logs (SSE) and RabbitMQ events.

Related documents:

* [Playbook author guide](../docs/docs/development/playbook-migration.md) (contract between the platform and a playbook)
* [Execution environment images](ee/README.md) (how images are built and selected)
* [Architecture page of the user documentation](../docs/docs/getting-started/architecture.md)

## Diagrams

All diagrams are draw.io files (uncompressed XML, no embedded images) in [`docs/diagrams`](docs/diagrams). Each one is
exported next to its source as SVG and PNG. Edit the `.drawio` file (https://app.diagrams.net or the draw.io desktop
app) and export again.

| Diagram | Source | Export |
|---|---|---|
| System context and architecture | [architecture.drawio](docs/diagrams/architecture.drawio) | [svg](docs/diagrams/architecture.svg), [png](docs/diagrams/architecture.png) |
| Job lifecycle (status machine) | [job-lifecycle.drawio](docs/diagrams/job-lifecycle.drawio) | [svg](docs/diagrams/job-lifecycle.svg), [png](docs/diagrams/job-lifecycle.png) |
| Sequence of a job | [job-sequence.drawio](docs/diagrams/job-sequence.drawio) | [svg](docs/diagrams/job-sequence.svg), [png](docs/diagrams/job-sequence.png) |
| Security and identity flow | [security-flow.drawio](docs/diagrams/security-flow.drawio) | [svg](docs/diagrams/security-flow.svg), [png](docs/diagrams/security-flow.png) |
| Container and workspace layout | [job-workspace.drawio](docs/diagrams/job-workspace.drawio) | [svg](docs/diagrams/job-workspace.svg), [png](docs/diagrams/job-workspace.png) |

![Architecture](docs/diagrams/architecture.png)

## Module layout

```
ansible_service/
  ansible_service.api/                      REST interface, DTOs and the event message (shared with the callers)
    AnsibleJobsRestApi, AnsibleJobsRestApiConfig (BASE_PATH /jobs, header name)
    model/   AnsibleJobCreateRequest, AnsibleActionDTO, AnsibleJobDTO, AnsibleJobStatus, AnsibleJobErrorCode, ...
    messaging/ AnsibleJobEventMessage (exchange "ansible", routing key prefix "ansible-job")
  ansible_service.service/
    ansible_service.service.client/         used by Resource Management and Service Management
      AnsibleJobSubmitter, AnsibleServiceClient(Factory), ServiceAuthorizationRequestInterceptor
      events/ AnsibleJobEventListener, AnsibleJobEventDispatcher, AnsibleJobEventHandler
    ansible_service.service.app/            the Spring Boot application (port 9030)
      jobs/        JobRestController, JobService, JobRunner, JobRecovery, PreparedContexts, LogStreamHub, SecretMasker
      context/     JobContextResolver, VaultSecretReader(Factory), SecretOutputs, PreparationErrors
      targets/     client of the execution-targets endpoint of Resource Management
      workspace/   RepoFetcher, PrivateDataDirBuilder, InventoryBuilder, ExtraVarsBuilder, TarWriter
      launcher/    DockerJobContainerLauncher, RunnerEventParser, FollowingLogStream
      security/    CallerVerifier, JobAccessGuard, JobIdentity, Issuers
      messaging/   OutboxPublisher, AnsibleJobEventSender
      persistence/ JPA entities (jobs, events, log chunks, outbox)
      config/      AnsibleServiceProperties, JobBeans, SecurityBeans, DockerConfig, AsyncConfig
  ee/                                       Base execution environment image (capability and profiler images: their repositories)
  docs/diagrams/                            draw.io diagrams and their exports
```

## Job lifecycle

![Job lifecycle](docs/diagrams/job-lifecycle.png)

| Status | Meaning |
|---|---|
| `PENDING` | Accepted and stored, waiting for a free execution slot (`jobs.parallelism`, queue `jobs.max-queued`) |
| `PREPARING` | Repository fetched, workspace built, image pulled |
| `RUNNING` | `ansible-runner` container started |
| `SUCCESSFUL` | Exit code 0 (and, if requested, the secret outputs were written to Vault) |
| `FAILED` | See `errorCode` (`PLAYBOOK_FAILED`, `REPO_CLONE_FAILED`, `IMAGE_PULL_FAILED`, `IMAGE_NOT_ALLOWED`, `INVALID_REQUEST`, `SECRET_ACCESS_DENIED`, `SECRET_OUTPUT_NOT_CONFIGURED`, `DEPENDENCY_UNAVAILABLE`, `SERVICE_RESTARTED`, `INTERNAL_ERROR`) |
| `CANCELED` | Canceled by the owner or an admin in any non-final state |
| `TIMED_OUT` | Exceeded `action.timeoutMinutes` (default `jobs.default-timeout-minutes`, at most `jobs.max-timeout-minutes`) |

Rules:

* Everything needed to run a job is resolved **synchronously at creation** (`POST /jobs`) with the token of the
  caller, because that token is fresh at this moment. If this fails, no job is stored and the caller gets an error
  (400, 403, 404 or 503 with the `errorCode` in the problem detail). On success the answer is `202 Accepted`.
* Every status change stores the job and its outbox entry in one database transaction. An event is published for each
  status change (see [Events](#events)).
* A started job is never reclassified once its outcome is known. If the final status cannot be stored (3 attempts), the
  job keeps its previous status and `JobRecovery` fails it after the next restart.

## Sequence of a job

![Sequence of a job](docs/diagrams/job-sequence.png)

## REST API

Base path `/ansible-service` (context path, behind Traefik), port `9030`. Swagger UI: `/ansible-service/swagger-ui/index.html`.
All endpoints need a user JWT (`Authorization: Bearer ...`).

| Method and path | Purpose |
|---|---|
| `POST /jobs` | Create and start a job. Additionally needs the header `X-Slm-Service-Authorization` (only Resource Management and Service Management may create jobs). Answers `202` with the job (status `PENDING`) |
| `GET /jobs?resourceId=&status=&user=&since=` | Jobs visible to the caller (`resourceId`: jobs that have this resource among their resources): own jobs, all jobs of the issuer for `slm-admin`. `user` (owner subject, admins only, ignored for others) and `since` (ISO-8601 instant, `createdAt >= since`) filter further |
| `GET /jobs/{jobId}` | One job (status, `errorCode`, `errorMessage`, timestamps, `artifactData`, `recap`; `logsPurgedAt` and `logRetentionDays` once the log retention removed the log) |
| `GET /jobs/{jobId}/logs` | Complete masked log as `text/plain`. If the log retention removed the log: `200` with an empty body and the headers `X-Slm-Logs-Purged-At` (ISO-8601 time of the removal) and `X-Slm-Log-Retention-Days` |
| `GET /jobs/{jobId}/logs/stream` | Live log as Server-Sent Events (`log` events and a final `status` event); maximum duration `jobs.log-stream-timeout` |
| `GET /jobs/{jobId}/events` | Structured runner events (counter, event, host, task, failed, stdout; `stdout` is removed by the log retention, the events stay) |
| `POST /jobs/{jobId}/cancel` | Cancel a non-final job. `202`; `409` if the job is already final or not run by this instance |
| `GET /admin/status` | Admin only (`403` otherwise), scoped to the caller's issuer: `jobCounts` per status, `failedLast24h`, `runningJobs`, `queuedJobs` (PENDING + PREPARING), the supported `playbookContract` and the non-secret `config` (default image, allowed image prefixes, parallelism, queue and resource limits) |
| `GET /admin/images` | Admin only: the default image, every image used by jobs of the issuer in the last 30 days (newest first) and every image a pull was started for via the admin API since the last restart (alphabetically, without job usage; in memory, lost on restart) (`image`, `present` on the Docker engine, `lastUsedAt`, `usedByJobs`, `isDefault`, `pulling`, `lastPullError`). `503` if the Docker engine cannot be queried |
| `POST /admin/images/pull` | Admin only. Body `{"image": "..."}`; the image must be allowed (`400` otherwise). Pulls in the background and answers `202` `{image, state: "PULLING"}`; `409` if this image is already being pulled. `pulling` and `lastPullError` (in memory, lost on restart) are shown by `GET /admin/images` |

Request (`AnsibleJobCreateRequest`):

| Field | Meaning |
|---|---|
| `action.repo`, `action.ref`, `action.playbook` | Playbook repository (https only), branch, tag or commit id, relative path of the playbook |
| `action.image` | Execution environment image (must match `jobs.allowed-image-prefixes`); the default image is only a fallback |
| `action.connectionTypes` | Connection types of the target hosts (required if `targets` are set) |
| `action.secretRefs[]` | Vault KV secrets (`name`, `engine`, `path`) exposed as `slm_secrets.refs.<name>` |
| `action.repoCredentialRef` | Vault KV secret with `username` and `password` for a private repository |
| `action.timeoutMinutes`, `action.resources` (`cpus`, `memoryMb`) | Limits, bounded by `jobs.max-*` |
| `action.tokenAccess` | Not supported yet, rejected with 400 `TOKEN_ACCESS_NOT_SUPPORTED` |
| `targets[]` | Target resources (`resourceId`, optional extra inventory `groups`), e.g. cluster members; the job is linked to all of them. At most `jobs.max-resources`, no duplicates; without targets the job runs on localhost only |
| `serviceName` | Optional capability service whose meta is provided; its secrets only for exactly one target |
| `vars` | Non-secret playbook variables (top-level extra vars, at most 256 KiB as JSON) |
| `secretVars` | Secret playbook variables (`slm_secrets.params.*`, at most 100 entries); never stored |
| `correlation` (`type`, `id`) | Opaque reference of the caller, returned unchanged in every event |
| `secretOutputPath` | Vault location `<engine>/<path>` for the secrets the playbook returns |

## Contract for playbooks

Full description: [Playbook author guide](../docs/docs/development/playbook-migration.md). Summary:

**Version.** The contract has a version `MAJOR.MINOR` (major: breaking, minor: additive), currently **1.0** (`PlaybookContract` in `ansible_service.api`, reported by `GET /admin/status` as `playbookContract`). Capabilities declare the version they were written for (`"playbookContract"` in `capability.json`); Resource Management accepts a capability with Ansible actions only if the major is equal and the minor not greater. Changing anything below requires a new contract version.

**Extra vars** (`env/extravars`). Every string value is tagged `!unsafe` (never templated).

```yaml
slm:
  job_id: "<uuid>"
  resource_ids: ["<uuid>", ...]    # target resources in request order
  service_name: "..."              # if given
  capability_service_id: "<uuid>"  # if the capability service was resolved
  service_meta: { ... }            # non-secret meta of the capability service
  platform: { hostname, keycloakUrl, resourceManagementUrl, serviceManagementUrl }   # if configured (camelCase keys, blank ones omitted)
slm_secrets:
  capability: { ... }              # secrets of the capability service
  params: { ... }                  # secretVars of the request
  refs: { <name>: { ... } }        # action.secretRefs by name
# plus every key of the request's `vars` as top-level variable
```

Reserved names (rejected with 400): `slm`, `slm_secrets`, names starting with `ansible_`, `inventory_` or `playbook_`,
and Ansible magic variables (`hostvars`, `groups`, `inventory_hostname`, ...).

**Inventory.** `inventory/hosts.yml` always contains `localhost` (connection `local`) in `all`. Target hosts are grouped
by connection type in lower case (`ssh`, `winssh`, `winrm`, `http`, `tcp`), by member type and service tags (characters
other than `[A-Za-z0-9_]` become `_`). Every host is also in the groups given for its resource in `targets[].groups`. Connection and become variables are written to `inventory/host_vars/<host>.yml`
(WinRM uses `psrp`). Use `hosts: ssh` or `hosts: all:!localhost` instead of `hosts: all`.

**Results.** Only via `set_stats`; the data of the final `playbook_on_stats` event becomes `artifactData`
(maximum 1 MiB, masked, otherwise dropped). Secret results go under the reserved key `slm_secret_outputs`:

```yaml
- ansible.builtin.set_stats:
    data:
      service_meta: { node_exporter_port: "9100" }            # -> artifactData
      slm_secret_outputs: { kubeconfig: "{{ kube_conf }}" }   # -> Vault, never in artifactData
```

`slm_secret_outputs` must be a map of names to string values. It is removed from `artifactData`, events, logs and API
responses and written to Vault (`secretOutputPath`, merged with existing keys) by the service **only after exit code 0**.
Without `secretOutputPath` the job fails with `SECRET_OUTPUT_NOT_CONFIGURED`; an invalid structure fails with
`PLAYBOOK_FAILED`.

## Security model

![Security and identity flow](docs/diagrams/security-flow.png)

**Authentication.** Keycloak (one issuer per tenant). Every request needs a valid user JWT. A job is created with two
tokens of the **same issuer**:

* `Authorization: Bearer <user JWT>`: decides whose rights are used (resource management, Vault) and who owns the job.
* `X-Slm-Service-Authorization: Bearer <service-account JWT>`: proves that an allowed SLM service submits the job.

The `CallerVerifier` accepts the service token only if all of the following hold, otherwise the answer is 403 without
detail:

1. It validates against the decoder of an issuer from `security.allowed-issuers` or `allowed-callers` (unknown issuers
   are rejected before OIDC discovery).
2. It contains the audience `security.audience` (default `ansible-service`; the Keycloak clients
   `resource_management` and `service_management` need an audience mapper).
3. It is a service account: `preferred_username == service-account-<azp>` and `client_id == azp`.
4. `(issuer, azp)` is an allowed caller: every issuer of `allowed-issuers` combined with every client id of
   `allowed-client-ids` (default `resource_management`, `service_management`), plus explicit `allowed-callers`.
5. Its issuer equals the issuer of the `Authorization` token (tenant binding).

**System jobs.** A job is a system job only if the `Authorization` token is the very same service account (same issuer
and subject) and that account is listed in `security.system-callers` (default empty). System jobs read Vault with the
admin client, therefore their `secretRefs` and `repoCredentialRef` may only address the engines in
`security.system-job-secret-engines` (default empty: none). User jobs read Vault with the user's own JWT login.

**Authorization of reads.** `JobAccessGuard`: the owner (issuer and subject) and users with the role
`security.admin-role` (default `slm-admin`) of the same issuer. Jobs are never visible across issuers; other jobs answer 404.

**Secret engines.** Caller supplied refs (`secretRefs`, `repoCredentialRef`) must not address the `credentials`
engine (host credentials are only read through the `credentialId` that resource management returns for the target) and
must not contain `.` or `..` segments. `secretOutputPath` must be a relative path of plain segments below one of
`security.secret-output-prefixes` (default `resources`; empty disables the channel), never below `credentials`. The
Vault login for the output path happens at job creation, because the user token may have expired when the job ends.

**Masking.** `SecretMasker` replaces all known secret values (credentials, secret refs, secret vars, capability
secrets, repository credentials, returned secret outputs) with `********` in log lines, event fields, `artifactData`,
recap host names and error messages before anything is stored or streamed. Derived forms are masked as well (CRLF
normalised, single lines of multi-line secrets, JSON-escaped, URL-encoded). Values shorter than 4 characters are not masked.

**Container hardening.** Job containers run as `1000:0` with `no-new-privileges`, all capabilities dropped, at most 512
processes, CPU and memory limits without swap, a 256 MB tmpfs on `/tmp`, in the dedicated network `slm-jobs`. They hold
no platform credentials: Keycloak, Vault, Consul and RM tokens never enter the workspace. Docker is reached through a
socket proxy that only allows containers and images. Images must match `jobs.allowed-image-prefixes`.

**Hygiene.** The prepared context lives only in memory; `secretVars` are removed from the stored request;
exceptions are never logged or stored with their messages (Feign, Vault and Docker messages can contain tokens);
unhandled errors do not expose messages; the Feign loggers of the service must never be set to `DEBUG`.

## Configuration

Source of truth: `ansible_service.service.app/src/main/resources/application.yml` and `AnsibleServiceProperties`.
Invalid values fail the start with a message naming the property. In the stack, values are provided through Consul and
environment variables.

| Property | Default | Meaning |
|---|---|---|
| `server.port`, `deployment.path` | `9030`, `/ansible-service` | Port and context path |
| `database.host/port/schema/username/password` | `localhost`, `3306`, `ansible_service`, ... | MariaDB (Hibernate `ddl-auto: update`) |
| `spring.rabbitmq.*` | `localhost:5672` | Broker for the events |
| `vault.url`, `vault.app-role.role-id/secret-id` | AppRole `ansible-service` | Admin access for system jobs |
| `keycloak.tenants.config-path` | `consul:keycloak` | Tenant configuration (issuers) |
| `ansible-service.jobs.parallelism` | `10` | Jobs running at the same time |
| `ansible-service.jobs.max-queued` | `100` | Jobs waiting for a slot; more get 503 |
| `ansible-service.jobs.default-timeout-minutes` / `max-timeout-minutes` | `20` / `240` | Timeout of a job |
| `ansible-service.jobs.default-cpus` / `max-cpus` | `1.0` / `4.0` | CPU limit of a container |
| `ansible-service.jobs.default-memory-mb` / `max-memory-mb` | `1024` / `8192` | Memory limit of a container |
| `ansible-service.jobs.default-image` | `ghcr.io/eclipse-slm/ansible-ee-base:1.0.0` | Fallback if an action names no image; the base image has its own version (`ee/base/VERSION`), independent of the SLM version |
| `ansible-service.jobs.allowed-image-prefixes` | `ghcr.io/eclipse-slm/` | Entry ending in `/`: namespace prefix; otherwise exact repository with optional `:tag` or `@digest` |
| `ansible-service.jobs.container-uid` / `container-gid` | `1000` / `0` | User of the job container |
| `ansible-service.jobs.repo-cache-dir` | `/var/lib/ansible-service/repos` | Bare repository cache (volume) |
| `ansible-service.jobs.max-resources` | `50` | Limit of `targets` |
| `ansible-service.jobs.max-concurrent-resolutions` | `16` | Contexts resolved at the same time at creation; more get 503 |
| `ansible-service.jobs.resolve-timeout-seconds` | `30` | Deadline of the resolution (503 afterwards); callers' read timeouts must exceed it |
| `ansible-service.jobs.log-stream-timeout` | `PT6H` | Maximum duration of an SSE log stream |
| `ansible-service.jobs.log-retention.max-age` | `90d` | Log retention: the log of a job is removed once the job finished longer ago (plain numbers are days, e.g. `30`, `30d`, `12h`, `P30D`). `0` or empty disables the cleanup. Jobs themselves are never deleted, see [Operations](#operations) |
| `ansible-service.jobs.log-retention.cleanup-cron` | `0 45 3 * * *` | Schedule of the log retention cleanup (`-` disables the schedule) |
| `ansible-service.jobs.log-retention.job-batch-size` / `row-batch-size` | `100` / `1000` | Jobs handled together / rows deleted or updated per statement and transaction (short locks) |
| `ansible-service.docker.host` | `tcp://docker-socket-proxy:2375` | Docker socket proxy |
| `ansible-service.docker.job-network` | `slm-jobs` | Network of the job containers |
| `ansible-service.platform.hostname`, `keycloak-url`, `resource-management-url`, `service-management-url` | empty | Non-secret `slm.platform` values for playbooks (blank entries omitted) |
| `ansible-service.security.allowed-issuers` | `https://${SLM_HOSTNAME:localhost}/auth/realms/fabos` | Issuers (tenants) whose callers may create jobs |
| `ansible-service.security.allowed-client-ids` | `resource_management`, `service_management` | Client ids allowed for every allowed issuer |
| `ansible-service.security.allowed-callers[]` | empty | Additional explicit `issuer` / `client-id` pairs |
| `ansible-service.security.system-callers[]` | empty | Service accounts allowed to run system jobs |
| `ansible-service.security.admin-role` | `slm-admin` | Role that sees all jobs of its issuer |
| `ansible-service.security.audience` | `ansible-service` | Required audience of the service token |
| `ansible-service.security.system-job-secret-engines` | empty | KV engines refs of system jobs may address (fail closed) |
| `ansible-service.security.caller-secret-engines` | `service-repositories` | KV engines whose refs of user jobs are read with the admin client (users have no Vault policy for the registry credentials of service repositories); the Vault policy `ansible-service` must allow reading them |
| `ansible-service.security.secret-output-prefixes` | `resources` | Allowed Vault locations for `secretOutputPath` (empty: channel disabled) |
| `ansible-service.outbox.interval-ms` | `1000` | Publishing interval of the outbox |
| `ansible-service.outbox.cleanup-cron` | `0 30 3 * * *` | Cleanup of published outbox entries (older than 7 days) |

Connecting to unreachable target hosts fails fast because the EE base image sets `ANSIBLE_TIMEOUT=10` and
`ANSIBLE_SSH_RETRIES=1` (see `ee/README.md`); this is not a task timeout. Images that are not built from `ee/base` keep
Ansible's own defaults.

## Events

Every status change of a job is published to the topic exchange **`ansible`** (durable) with the routing key
**`ansible-job.changed`** (prefix `ansible-job`, event type `CHANGED`). Message `AnsibleJobEventMessage` (JSON):

```json
{ "jobId": "uuid", "status": "SUCCESSFUL", "correlation": { "type": "CAPABILITY_INSTALL", "id": "..." },
  "errorCode": null, "errorMessage": null, "artifactData": { "service_meta": { } }, "eventType": "CHANGED" }
```

* Delivery is **at least once** (transactional outbox, in insertion order). Consumers must be idempotent and act only on
  final statuses (`AnsibleJobStatus.isFinal()`).
* Deserialisation is tolerant: unknown properties are ignored and unknown `status` / `errorCode` values become `null`
  (treat `null` status as not final and ignore the event).
* `artifactData` is set once the job has finished its run and never contains secrets (`slm_secret_outputs` is removed).

## Caller integration

Resource Management and Service Management use the `ansible_service.service.client` module.

* **Submit.** `AnsibleJobSubmitter.submit(userToken, action, resourceId, serviceName, vars, secretVars, correlation,
  secretOutputPath)` (one resource) or `submitToTargets(userToken, action, targets, ...)` (several resources with groups) sends the user token as `Authorization` and the own service-account token of
  the same issuer as `X-Slm-Service-Authorization` (`ServiceAuthorizationRequestInterceptor`, supplier per issuer, no
  fallback). Errors surface as `AnsibleJobRejectedException` (fixed message, status, `errorCode`, `isOutcomeUnknown()`);
  `AnsibleJobRejectionStatus` maps them to the HTTP status of the caller (400, 403, 404, else 503). **A job is submitted
  exactly once**: `POST /jobs` is never retried. If the outcome is unknown the job may exist; reconcile by correlation or
  wait for the event.
* **Registries.** `ClusterJobRegistry` (Resource Management) and `ServiceJobRegistry` (Service Management) register a
  running operation under `<correlationType>:<id>` **before** submitting (so an early event finds it), allow one
  operation per key (`409` otherwise), keep it in memory and drop it after the action timeout plus the stale grace period
  (`stale-grace-minutes`, default 90). Capability install and uninstall use `CapabilityJobExecutor` with the correlation
  types of the capability job.
* **Events.** `AnsibleJobEventListener` binds a **durable** queue to the exchange `ansible` (`ansible-job.*`, re-declares
  after broker restarts, drops unreadable messages). `AnsibleJobEventDispatcher` hands each event to the
  `AnsibleJobEventHandler` that owns its `correlation.type` (`CapabilityJobEventHandler`, `ClusterJobEventHandler`,
  `ServiceJobEventHandler`); events with other or no correlation are ignored; a failing handler never stops the listener.
  Handlers must be idempotent and process final statuses only.
* **Execution targets.** The ansible_service calls `POST /resources/execution-targets` of Resource Management with the
  user's token to get hosts (name, address, port, connection type, groups, `credentialId`), the capability service
  secret reference and the service meta.
* Because the registries are in memory, **only one replica of Resource Management and of Service Management** may consume the job events.

## Execution environment images

Playbooks run in execution environment images that contain all collections, roles and Python packages; jobs install
nothing at start. A capability that needs more than `ansible.builtin` builds its own image
`ghcr.io/eclipse-slm/ansible-ee-<name>:<capability tag>` from an `execution-environment/` directory in its repository
(reusable workflow `.github/workflows/build-execution-environment.yml` of this repository) and references it with
`"image"` next to `"ref"` in its definition. Actions without image run in the default image, the base image
`ansible-ee-base:1.0.0` (own version in `ee/base/VERSION`, independent of the SLM version; capability images build
`FROM` a fixed base version as well). Profilers bring their image the same way. See [ee/README.md](ee/README.md) for the base image, the build
(`ee/build.sh`), how an action selects its image and how to add a capability image.
The same workflow publishes a test variant `<image>:<tag>-molecule` (capability image plus molecule); capability
repositories test their playbooks with molecule in it, in containers on GitHub Actions
(`.github/workflows/molecule-container-test.yml`) and on VMs with Jenkins, see
[ee/README.md, Molecule tests](ee/README.md#molecule-tests).

## Container and workspace layout

![Container and workspace layout](docs/diagrams/job-workspace.png)

The workspace is built in memory (`PrivateDataDirBuilder`), packed as tar (`TarWriter`, owner `1000:0`) and copied into
the created container before it starts, so no filesystem is shared with the Docker host. The container runs
`ansible-runner run /runner -p <playbook> --ident <jobId> -j` with `HOME=/runner/home`.

## Operations

* **Single replica.** The service is stateful: contexts and running containers belong to one instance. Run exactly one
  replica. `POST /jobs/{id}/cancel` answers 409 for jobs not run by the instance that receives the call.
* **Docker access.** Only through a socket proxy (for example `tecnativa/docker-socket-proxy` with `CONTAINERS=1`,
  `IMAGES=1`, `POST=1`) and with long or disabled timeouts, because log streams and container waits stay open for the
  whole job. The job network `slm-jobs` must exist; job containers must reach the managed hosts from it.
* **Docker log driver.** Job containers use `json-file` without rotation. A re-attach replays the complete output, so the
  Docker daemon must not configure rotation (`max-size` / `max-file`) for the default `json-file` driver.
* **Repository cache.** `ansible-service.jobs.repo-cache-dir` holds one bare repository per URL. It is only a cache (a
  fetch happens for every job and a failed fetch fails the job), can be deleted at any time, and is never garbage
  collected: put it on a volume with enough space. Repositories need `https`, at most 200 MB and 20000 files per job.
* **Recovery.** At startup and every minute until all jobs are handled, `JobRecovery` handles jobs created before the
  start: `RUNNING` jobs whose container still exists are re-attached (on a separate executor, they do not take slots),
  all others fail with `SERVICE_RESTARTED`; leftover containers of `PENDING` / `PREPARING` jobs are removed because their
  workspace contains secrets. On shutdown, running containers keep running; waiting jobs stay `PENDING` and fail after the restart.
* **Back pressure.** Context resolution is bounded (`max-concurrent-resolutions`, `resolve-timeout-seconds`); a full
  executor queue answers 503 with `Retry-After: 30`.
* **Retention.** Jobs are **never deleted**: the job row (status, timestamps, resources, metadata, `artifactData`,
  `recap`) and its events stay as job history. The **log** takes most of the storage and is removed by the log retention
  (`ansible-service.jobs.log-retention.*`, default 90 days after the job finished, nightly): for jobs in a final state
  (`SUCCESSFUL`, `FAILED`, `CANCELED`, `TIMED_OUT`) the log chunks are deleted and the output (`stdout`) of the events is
  cleared; the events themselves (counter, type, host, task, failed flag, time) are kept. The job is marked with
  `logsPurgedAt` and `logRetentionDays`, so the API and the UI show that the log was removed by the cleanup instead of an
  empty log. Jobs that never wrote a log are not marked. The cleanup works in small batches with short transactions; an
  interrupted run continues in the next one. Published outbox entries are removed after 7 days. Job containers are
  removed when the job ends.
* **Health.** `/ansible-service/actuator/health`, registered in Consul.

## Admin UI

Admins find the page **Ansible Service** in the admin menu of the SLM UI (`/admin/ansible-service`). It uses the admin endpoints above and the job list filters and has three tabs:

- **Jobs**: all jobs of the issuer, filterable by status, resource id, user and creation time (last hour, 24 hours, 7 days, 30 days, all). A row opens the job detail page (for a job whose log was removed by the log retention, the Log tab shows when it was removed and the retention instead of an empty log), non-final jobs can be canceled. The list refreshes every 5 seconds while the page is open.
- **Operations**: job counts per status, running, queued and failed in the last 24 hours, the non-secret configuration and links to Swagger UI and the OpenAPI documentation.
- **Execution environments**: known images with presence, usage and last pull error. "Pull image" starts an asynchronous pull and polls every 3 seconds until it is finished.

## Known limitations

* **Late masking.** Secrets that exist only after the job started cannot be masked before they appear. Secret outputs
  are registered with the masker when the final stats event arrives, so a value printed earlier by a task (for example
  without `no_log`) is stored and streamed unmasked. Use `no_log: true` for tasks that handle secrets. There is no
  retroactive scrub of stored logs and events.
* **No masking after a restart.** The secrets of a job are never persisted. For a re-attached job, logs, events and
  `artifactData` after the restart are discarded; the job ends `SUCCESSFUL` or `FAILED` without them.
* **Prepared contexts are in memory.** Jobs that wait for a slot at a restart lose their context and fail with
  `SERVICE_RESTARTED`; the caller must submit again. This is also why a second replica cannot take over jobs.
* **Short secrets.** Values shorter than 4 characters are not masked.
* **`tokenAccess` is not supported** and rejected at creation.
* **Event delivery** is at least once; the callers' registries are in memory, so events of operations started before a
  restart of the caller are ignored.
* **Retention** of jobs, events and logs is not implemented (see Operations).
