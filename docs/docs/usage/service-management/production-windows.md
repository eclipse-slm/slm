# Production windows

Deploying, updating, rolling back or removing a service changes the target, and so does installing a capability or a
firmware update. On a machine in production that is only
allowed at certain times, e.g. during a maintenance window or while the machine is idle. A **production window** makes
jobs on a resource wait until such a time.

- The window belongs to the **target resource**, not to the job: an administrator assigns a production window profile
  to the resource. The resource management keeps the profiles and assignments and evaluates the windows; the service
  management asks it before it starts a job on the resource. Every deploy, update, rollback and undeploy of a service on that resource then waits for the window.
  Resources without a profile are not affected.
- The times come from the **AAS of the resource**: a *Production Calendar* submodel (IDTA 02067) and, optionally,
  properties of other submodels (e.g. the operating state of the machine). Any system can provide them, typically an
  adapter of the MES or a driver that reads the machine. The SLM does not talk to the MES itself.
- If the window cannot be determined (no calendar, calendar too old, AAS not reachable, value missing), it is
  **closed**. Jobs never start because of an error.
- **Jobs of the resource management** wait as well: installing or removing a capability, creating, scaling or deleting
  a cluster, preparing or activating a firmware update. See [Jobs on resources](#jobs-on-resources).

## Behaviour of a job

| Situation | Result |
|---|---|
| Resource has no profile | The job starts right away (HTTP 200, as before). |
| Window open now | The job starts right away (HTTP 200). |
| Window closed | The job is stored as *waiting* (HTTP 202, header `Location: /services/gated-jobs/{id}`). |
| The resource management does not answer | The job is refused (HTTP 503) and not stored; request it again later. |

A waiting job is checked every poll interval of its profile and at the start of the next calendar window. When the
window opens, the job is built and started at that moment (credentials and download links are created then, not
when it was requested). It runs as the SLM system user *on behalf of* the user who requested it.

**Rights are checked when the job is requested**, exactly as for a job that starts right away: access to the instance
or resource, the role `slm-operator`, and change control (agents and devices cannot let a job wait, and an operation
that needs an approved change request is refused at once with HTTP 409). Nothing is stored or replaced before these
checks pass.

**When the window opens, they are checked again.** The job ends as `FAILED` with the reason, if meanwhile

- the requester was deleted or disabled, lost the role `slm-operator` or became an agent or device,
- the requester lost the access to the service instance (for a deployment: to the target resource), or
- the resource came under change control.

While Keycloak or the resource management cannot be asked, the job keeps waiting. The rights of the requester do not
matter for the job of a change request: its approval authorised the job.

The [dependencies between service offerings](./service-offerings.md#updates-rollbacks-and-rollouts) are checked when
the job is requested and again when the window opens (as the SLM, against the instances that run then): with
enforcement `ENFORCE` a violation fails the job.

- **Timeout:** if the window does not open before the timeout of the profile, the job ends as `TIMED_OUT`.
- **Cancel:** the requester, users who may run jobs on the instance and administrators can cancel a waiting job; a
  job of a change request only administrators (cancelling it fails the approved change request). Agents and devices
  cannot cancel jobs.
- **One waiting job per instance:** a second update while one waits is refused (HTTP 409). A rollback, an undeploy or
  a job that skips the window (see below) replaces the waiting job; the waiting job of a change request only if an
  administrator or another change request asks for it (otherwise HTTP 409). A job that is being started cannot be
  replaced (HTTP 409, try again when it has started).
- **Another job still running** on the instance when the window opens: the waiting job starts at the next check.
- **Profile changed** while jobs wait: the new settings apply from the next check. Removing the assignment of a
  resource does not release waiting jobs; they keep their profile until they start, time out or are cancelled. If the
  profile is deleted, the jobs that still wait for it end as `FAILED`.
- **Resource management not reachable** while jobs wait: they keep waiting and are checked again at the next poll
  interval.

States of a waiting job: `AWAITING_APPROVAL` (only jobs on resources, see below), `WAITING`, `STARTING` (being submitted, can no longer be cancelled), `STARTED`, `TIMED_OUT`,
`CANCELLED`, `FAILED`. A job that was `STARTING` when the service management stopped is not started again (it may
already have been submitted) but ends as `FAILED`; check the instance before requesting it again.

### Jobs on resources

Capability, cluster and firmware jobs are stored by the resource management. They behave like waiting service jobs,
with these differences:

- The answer 202 has the header `Location: /resources/gated-jobs/{id}`. `GET /resources/gated-jobs` lists the jobs a
  user requested and those whose resources the user can all access, administrators see all;
  `POST /resources/gated-jobs/{id}/cancel` cancels a waiting job (role `slm-operator`; the requester, an administrator
  or a user who may change all resources of the job). The UI shows them above the devices and clusters.
- **Clusters:** the windows of the cluster and of all its members count, for scaling also the one of the added resource.
  The job starts when **all** of them are open at the same time; the shortest timeout applies. If members were added to
  the cluster while the job waited, it ends as `FAILED`.
- **One waiting job per resource:** another capability, cluster or firmware job on one of its resources is refused
  (HTTP 409) until the waiting job has started or is cancelled. Jobs that still await approval do not count.
  An emergency change request replaces the waiting job; its own change request, if it has one, fails.
- **Rights and change control** are checked when the job is requested and, as for service jobs, again when the windows
  open. On a resource under change control the job first waits in the state `AWAITING_APPROVAL` for a
  [change request](./change-requests.md#changes-of-resources). If a resource comes under change control while a job without
  a change request waits, the job ends as `FAILED`.
- The job starts with the service account of the resource management *on behalf of* the requester, who gets the
  notifications and may read its log. The playbook must therefore come from a source that is
  allowed for system jobs (`ANSIBLE_SERVICE.SYSTEM_JOB_PLAYBOOK_SOURCES`), otherwise the job ends as `FAILED`.
- **No window needed:** adding an existing installation or cluster without installing it, and the forced deletion of a
  failed cluster, because no job runs on the resources. The import of resources with capabilities does not check windows either.
- The parameters of a waiting job (they can contain passwords) are not returned by the API and are deleted when the
  job starts or ends.

### Jobs that skip the window

- **Automatic rollback** after a failed post-deployment check: it undoes an update that just ran in the window, so
  it starts right away. It is recorded as a change request of type `SYSTEM` (requester: the SLM itself, approved by the
  rule `rule:post-deployment-check`, no person involved), so the change history of the instance shows it like every other
  change. The change request names the failed update (trigger `POST_DEPLOYMENT_CHECK`) and ends with the rollback job.
- **Emergency change requests**: executed by an administrator and reviewed afterwards, they start right away.
- **Extensions** can let a job skip the window (Java SPI `JobGateBypass`).

All are logged and sent as event `GATE_BYPASSED` with the reason.

### Change requests

A job of an approved (standard) change request waits for the window like any other job; the change request stays
*executing* meanwhile. When the window opens, the job starts within the change request, so change control lets it
pass for exactly the approved targets. If the change request is no longer executing by then, the job does not start.
If the job times out or is cancelled, the change request fails with that reason. Only the job of the change request
completes it: other jobs on the same instance that finish meanwhile do not. A [rollout](./service-rollouts.md) is the
exception: its change request covers many jobs, so a job that does not start only fails its target, and the rollout
completes the change request.

The events of the job at its gate (`GATE_WAITING`, `GATE_OPENED`, `GATE_BYPASSED`, `GATE_TIMEOUT`, `GATE_CANCELLED`,
`GATE_FAILED`) are also entered in the log of its change request as `JOB_GATE` with the reason, so the history of the
change request shows why and for how long it waited.

The approval of a change request is valid for a limited time (`approvalValidityHours` of change control, default 72).
A job of a change request therefore waits at most until its window timeout or until the approval expires, whichever
comes first; after that the change request fails ("The approval expired at …") and the job does not start. The same
applies if an autonomy policy that approved the change request is switched off meanwhile.

### Devices

The SLM holds back its own jobs, not what a device does locally. A device that applies changes on its own (e.g. a local
guard) asks for the window of the resource its service instance runs on:

`GET /services/instances/{serviceInstanceId}/production-window` of the Service Management API returns `hasWindow`,
`open`, `openUntil` and `nextWindowStart`. Without a window `hasWindow` is `false` and `open` is `true`. Only the client
of the service instance itself (`slm-service-<service instance id>`, role `slm-device`) may ask, and only for its own
instance (otherwise 403). If the state is not known at the moment, the answer is 503.

The SLM cannot enforce the window on the device. The device must treat every answer other than 200 like a closed window.
While it cannot reach the SLM, it should use the last answer only for a short time and never beyond `openUntil`.

## Profiles

Administrators manage profiles under **Admin → Production windows** (tab **Profiles**; the tab **Resources**
assigns them) or via
`/resources/production-windows/profiles` of the resource management. One profile is usually assigned to many resources.

| Field | Meaning |
|---|---|
| `calendarSemanticId` | Semantic id of the calendar submodel; default `https://admin-shell.io/idta/SubmodelTemplate/ProductionCalendar/1/0` |
| `windowVariables` | iCalendar properties whose periods are windows, default `X-MAINTENANCE`; e.g. `X-BREAK` or an own `X-CHANGE-WINDOW` |
| `nonProductionTime` | Also open outside the production time (outside all shifts of the calendar) |
| `minRemainingWindowMinutes` | Only start if the window stays open at least this long |
| `maxCalendarAgeMinutes` | Closed if the calendar was not updated within this time (`DTSTAMP`/`LAST-MODIFIED`); empty: no limit |
| `conditions` | Values in the AAS that must hold as well, see below |
| `timeoutMinutes` | How long a job waits at most (default 1440, at most 43200 = 30 days) |
| `pollIntervalSeconds` | How often a waiting job is checked (default 60, at least 10) |

A profile without window variables and without `nonProductionTime` ignores the calendar and only uses conditions.

### Conditions

A condition compares a property in a submodel of the resource:

```json
{
  "submodelSemanticId": "https://example.com/ids/sm/OperatingState",
  "idShortPath": "State",
  "operator": "IN",
  "values": ["IDLE", "STOPPED"],
  "timestampPath": "LastUpdate",
  "maxAgeSeconds": 120,
  "description": "machine is idle"
}
```

Operators: `EQUALS`, `NOT_EQUALS`, `IN`, `NOT_IN`, `LESS_THAN`, `GREATER_THAN` (numeric, compared with the first
value). With `timestampPath` the property at that path (an `xs:dateTime` in the same submodel) must be at most
`maxAgeSeconds` old, so a value nobody maintains any more keeps the window closed. Timestamps more than 5 minutes in
the future (also the `DTSTAMP` of the calendar) close the window as well.

Prefer allow-lists (`EQUALS`, `IN`): with `NOT_EQUALS` / `NOT_IN` an unexpected or garbled value opens the window.
The window is also closed if the resource has more than one submodel with the semantic id of the calendar or a
condition, and if `nonProductionTime` is set but the calendar has no events at all.

### Assignment

`PUT /resources/production-windows/assignments/{resourceId}` with `{"profileId": "..."}`, or several at once with
`PUT /resources/production-windows/assignments`. `GET /resources/production-windows/resources/{resourceId}/state`
of the resource management shows whether the window of a resource is open now and when the next one starts
(administrators, and users who can access the resource). Without a `profileId` in the answer the resource has no window. Profiles and assignments can only be read by administrators.

### Audit log

Every change of a profile or an assignment is recorded: who changed it, when, and the old and new values. Removing the
window of a resource is recorded as well (`PROFILE_UNASSIGNED`), since its jobs no longer wait afterwards. Requests that
change nothing leave no entry, and a change that cannot be recorded is not made. Entries cannot be changed or deleted
through the API.

Administrators read the log, newest first, with `GET /resources/production-windows/audit`; `resourceId` limits it to the
assignment of one resource, `limit` (default 100, at most 1000) sets the number of entries.

## Providing the data (contract for adapters)

An adapter (MES, planning system, machine driver) **serves the submodels itself, read-only**, and registers them at the
AAS of the resource. It does not write them into the AAS repository of the SLM, because every user with the BaSyx write
role can change submodels there.

1. **Calendar:** a submodel with semantic id `https://admin-shell.io/idta/SubmodelTemplate/ProductionCalendar/1/0`
   and a `File` element `calendar` holding an iCalendar (`text/calendar`).
   - Shifts are `VEVENT`s, recurring ones with `RRULE`.
   - Windows are periods in the window variables, e.g. `X-MAINTENANCE:20261218T060000Z/20261218T080000Z`
     (`start/end`, `start/duration` or `start-end`). A period on a recurring event recurs with it (IDTA 02067).
     **Write a one-off window (a single maintenance) as its own `VEVENT` without `RRULE`**, otherwise it opens
     at every occurrence of the shift.
   - Set `DTSTAMP` or `LAST-MODIFIED` on every update if profiles use `maxCalendarAgeMinutes`.
   - Instead of an own `calendar` file, the submodel may point with the `ReferenceElement` `inheritedFrom` to the
     calendar submodel of a line or plant (registered in the submodel registry); the whole calendar is inherited.
2. **Registration:** register the submodel descriptor at the shell `Resource_<resource id>` in the AAS registry
   (the SLM keeps descriptors that others added). Inherited calendars only need to be in the submodel registry.
3. **Endpoints:** the adapter serves the submodels over the AAS HTTP API (Submodel Repository, V3.0) and offers no way
   to change them. The SLM only reads submodels from the servers in
   `resource-management.production-windows.trusted-submodel-servers` and does not follow redirects. The endpoint in the
   descriptor must be exactly `<trusted server>/submodels/<id, base64url>`.
   **The id of the submodel must end with the id of the resource**, e.g. `urn:example:calendar:<resource id>`
   (inherited calendars of a line or plant: any id).
4. **Conditions:** serve the properties (and their timestamps) in a submodel of the resource and register it the same
   way; the same rules apply.

The time zone of times without `TZID` is `resource-management.production-windows.default-time-zone`.

::: warning Who can open a window
Whoever controls the data of a trusted submodel server can open the windows of the resources it serves. No server is
trusted by default, so windows stay closed until an administrator adds one. Only add servers that do not let users
write these submodels. Do **not** add the AAS environment of the SLM (`.../aas/environment`): every user with the BaSyx
write role (every user created in the SLM has it) and every service in the internal network can write there.

The AAS registry is only a directory. A user who changes the descriptors of a resource can close its window (missing,
second or untrusted submodel), but not open it.
:::

## Events

Exchange `services`, routing key `gated-job.<eventType>`, message `JobGateEventMessage` with `gatedJobId`,
`jobType`, `resourceId`, `serviceInstanceId`, `changeRequestId`, `requestedBy`, `detail` and `eventType`:
`GATE_WAITING`, `GATE_OPENED`, `GATE_TIMEOUT`, `GATE_CANCELLED`, `GATE_FAILED`, `GATE_BYPASSED`.
`serviceOrderId` is set when the job started an order.

The requester gets a notification (category `SERVICES`, sub category `PRODUCTION_WINDOW`) when the waiting job
starts, times out or fails, and when someone else cancels it or a rollback or undeployment replaces it. For jobs on
resources the category is `RESOURCES`; they send no events.

## Configuration

The `resource-management.*` properties belong to the resource management, `service-management.*` to the service
management.

| Property | Default | Meaning |
|---|---|---|
| `resource-management.production-windows.trusted-submodel-servers` | empty (no calendar and no condition is accepted) | Comma-separated base URLs (with path, without `/submodels`) of the submodel servers the SLM reads calendars and condition values from with its own token, e.g. `https://slm.example.com/mes-adapter` |
| `resource-management.production-windows.aas-timeout` | `10s` | Timeout of AAS requests |
| `resource-management.production-windows.default-time-zone` | `UTC` | Time zone of calendar times without `TZID` |
| `resource-management.production-windows.horizon` | `31d` | How far ahead the next window is searched |
| `resource-management.production-windows.tick-ms` | `10000` | How often waiting jobs on resources are looked at |
| `service-management.job-gates.tick-ms` | `10000` | How often waiting service jobs are looked at |
