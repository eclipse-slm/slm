# Change Requests

A **change request** describes a change to a service before it runs: deploy, update, roll back or remove a service
instance, or roll out to several instances at once. Changes of the resource itself (capabilities, clusters, firmware)
are covered as well, see [Changes of resources](#changes-of-resources). It names the target, the version and the option values, the reason
and a **risk class**. The risk class decides who has to approve it. Resources under **change control** accept these
operations only through an approved change request. Agents and devices never start jobs themselves: they propose a
change request.

::: info GO TO
Change requests
:::

The list can be searched and filtered by state. Click a change request to see what changes and to approve, reject,
withdraw or run it, depending on its state and your permissions.

This page describes how an approved change request is executed and what the SLM does when an execution does not end
as expected. Approval rules and automatic approvals are described in [Autonomy Policies](./autonomy-policies.md),
waiting for a production window in [Production Windows](./production-windows.md).

## What changes (diff)

The SLM shows what a change request does as a **diff that it builds itself** when the change request is created: the
content of the version the instance runs now against the target version (deployment definition, options, requirements,
ports, dependencies, post-deployment check), as unified diff. For a new instance the whole target version is shown as
added. Secret values are masked, a changed one is shown as `****** (changed)` (see
[secret values](service-offerings.md#secret-values)). A diff text sent by the requester is ignored, so an agent cannot describe its change differently from what it
does. A link to an external diff (e.g. a merge request) can still be attached as *diff reference*; it is shown as
declared by the requester. The values of the options are listed separately under *changes* with the value installed now
and the new one, secret ones masked.

An update may change **option values** as well, together with a new version or on the version the instance runs. Only
the options to change are listed, all others keep their value. Options that are not editable and those filled by the SLM
(system and deployment variables) cannot be changed.

## Execution

An approved change request is executed by the SLM itself (identity `slm-system`) on behalf of the person who decided
it. Right before the job starts, the SLM checks again that

- the approval is still valid (not expired, not revoked),
- the content is unchanged since the decision (content hash of version and option values),
- for an update, rollback or removal: the service instance still runs the version it ran when the change request was
  decided, and options to be changed still have the old value shown on the change request. If someone changed the
  instance in the meantime, the change request fails and a new one is needed.

While it runs, a change request may only start jobs that match it: the same targets, the **same action** (an update
cannot remove the instance) and the **approved version**. A rollout may update its targets and roll them back.

The jobs of the execution record the client the change request was made with (e.g. the web UI, an agent gateway or
the MCP server), so that the change log shows the original channel as *via*, not the SLM.

## Changes of resources

Capability installs and removals, creating, scaling and deleting clusters and firmware updates are jobs of the resource
management. On a resource under change control each of them needs a change request, **also for administrators**:

1. The job is requested as usual. If one of its resources is under change control, the resource management does not
   start it but stores it in the state `AWAITING_APPROVAL` and answers 202 with the stored job.
2. A change request with the target `resource-job:<id of the stored job>` and the action `RESOURCE_JOB` (for firmware
   `FIRMWARE_UPDATE`) asks for the approval. The UI opens the dialog for it right away; closing the dialog drops the job.
   Only the person or agent that requested the job can create it. The service management reads from the resource
   management what the job changes, a description sent by the requester does not count.
3. Once approved and executed, the job waits for the [production windows](./production-windows.md#jobs-on-resources)
   of its resources and starts. Right before the start, the approval and the access of the requester are checked again.

If the change request is rejected, withdrawn or fails before the job starts, the job is cancelled. A stored job nobody
approves ends as `TIMED_OUT`.

- **Agents** may request these jobs on resources under change control, because a person or a rule has to approve them. On
  all other resources, starting a job needs the role `slm-operator`, which agents cannot use. Devices never request one.
- **Emergencies:** an administrator executes the change request as an emergency change. It needs no approval, skips the
  production window and is reviewed afterwards.
- **Without a job** nothing can be approved: registering an existing installation or cluster without installing it and the
  forced deletion of a failed cluster are reserved to administrators on resources under change control (HTTP 409).
- If the service management does not answer whether a resource is under change control, the job is refused (HTTP 503)
  and not stored.

## When the result does not arrive

The service management follows running jobs in memory. If it restarts while a job runs, or the job's result is lost,
the change request would stay *executing*. A **watchdog** checks every change request that has been executing for
some minutes:

| What the watchdog finds | Result |
|---|---|
| The job still runs, or waits for a production window | Nothing; the change request keeps running. |
| The job ended, but its result was not taken over | The change request takes the job's result (*succeeded* or *failed*); the detail says that the result came from the job, and the service instance may not show it yet. |
| Neither a running nor a finished job is known | The change request fails: *the result of the execution was lost*. Check the service instance. |
| The execution runs longer than the execution timeout | The change request fails; the job may still run. |

The watchdog acts on a finished or lost execution only when two checks in a row find it, because a result may be on
its way. Rollouts report their end themselves and are not checked.

## Reviews of emergency changes

An administrator may execute an emergency change at once, without approval: in the dialog for the change request with
*Emergency: run now without approval*, or with `POST /change-requests/emergency`. Another administrator reviews it
afterwards, within one day. If the review is overdue, the change request gets the entry *review overdue* in its log,
and the administrators, the owners of the resource and the requester are notified once. Reviews of automatically
approved changes are handled by their autonomy policy.

## Reviews of local changes of a device

A device may change what a service instance runs with on its own, within its local autonomy (for example a guard on an
edge device that applies a parameter while offline). When it reports such a change as audit event
`LOCAL_CHANGE_APPLIED`, the service management records a change request with the action `LOCAL_CHANGE`: already
succeeded, with a pending review. A person who may approve the default risk class confirms it like any other review.

- The changed keys come from the `changes` object in the `details` of the event, the values before the change from the
  optional object `previous`, the due time from `reviewDueAt`. All of them and the named agent are statements of the
  device; verified is only which device reported them. The change request shows the old and new values with a note that
  they were reported, and its title names the change (`speed: 60 -> 70`). The old value is shortened to 200
  characters and shown as plain text. Keys that look secret (password, token, key, ...) get `******` as old value and
  in the title. A device that sends no `previous` gets a change request without old values.
- The device reads the result with its own events (`GET /services/instances/{id}/audit-events`, field
  `changeRequest`). It has
  no access to the change requests API, and `LOCAL_CHANGE` cannot be requested there.
- While the review is pending, no autonomy policy approves another change of the same service instance automatically
  (unless the policy allows stacking).
- An overdue review does not lower the autonomy level of a policy in the SLM: the report of one device must not
  restrict all targets of the policy. The device restricts itself. The change request gets the entry *review overdue*,
  and the approvers and owners are notified once.

## Risk classes

Administrators maintain the risk classes in the change management settings. A risk class cannot be deleted while it is
the default risk class or while change requests that are not finished yet use it (HTTP 409).

A risk class names who may approve: **approver roles** (e.g. `slm-approver`, `shift-lead`) and/or **approver groups**
(Keycloak groups including their subgroups). Without either, only administrators approve. Agents and devices never
approve, whatever role or group they have.

::: warning Approver groups grant approval rights
Every member of an approver group may approve changes of the class, also without the role `slm-approver`. Do not use
groups that own resources or services (e.g. a shared user group `/userGroups/<name>`) as approver groups: adding
someone to such a group to give them access would also let them approve changes. Use groups that exist only for
approvals, or approver roles.
:::

**Who sees the rules:** every user sees the level, name, description and the number of required approvals of the risk
classes. The approver roles and groups, whether agents may propose a class and whether it approves automatically, as
well as the global settings of the change control (`GET /change-management/settings`), are only visible to persons
with `slm-admin`, `slm-operator` or `slm-approver`. Agents and devices see the reduced view, so that they cannot align
their proposals with the rules.

## Agents and ownership of new instances

A new instance deployed by a change request of a person belongs to that person. An instance deployed by a change
request of an agent (also a service account or a device) belongs to the owner groups the target resource has when the
job starts; the agent may only operate it. If the resource has no owner groups, the instance belongs to the person who
approved the change request. If a rule approved it automatically, it belongs to nobody: only administrators have full
access and can assign owners. An agent never becomes owner of what it deployed.

## Jobs outside of change requests

Only the services of the SLM may start Ansible jobs (the Ansible service accepts jobs only from their service
accounts), and both the Service Management and the Resource Management check change control before every job that
changes a resource: service jobs, capability installs and removals, cluster jobs and firmware updates. There is no
direct way around a change request, for jobs on [resources](#changes-of-resources) also not for administrators.

## Access to change requests

A change request is visible to its requester, to administrators and to everyone who may read its targets. For a change
request the caller cannot see, every action (approve, reject, review, withdraw, execute) answers *not found* (404),
never with its state.

## Listing change requests

`GET /change-requests` returns the change requests the caller may see, newest first. With `page` (from 0) and `size`
(at most 500) it returns one page; without them it returns all. The header `X-Total-Count` gives the number of matching
change requests over all pages.

## Archiving

Administrators (role `slm-admin`) can archive finished change requests, for example when an environment is reset.
Archiving hides them from the default list (`GET /change-requests` shows them again with `includeArchived=true`); they
are never deleted, and each one gets the entry `Archived` in its change log. Change requests that are not final
(`DRAFT`, `SUBMITTED`, `APPROVED`, `EXECUTING`) are never archived, and neither are change requests whose [review](#reviews-of-emergency-changes) is still pending.

- `POST /change-requests/archive` takes a list of change request IDs.
- `POST /change-requests/archive/by-filter` selects the change requests itself. The body has the fields `before`
  (required, a point in time: only change requests that ended before it; the end is the time of finishing, else of the
  decision, else of creation), `states` (optional, a subset of `REJECTED`, `WITHDRAWN`, `SUCCEEDED`, `FAILED`; default:
  all of them) and `targetId` (optional, only change requests that target or affect this resource or service instance).
  The answer is `{"matched": n, "archived": m}`. With `?dryRun=true` nothing is changed and only `matched` is of
  interest.

```bash
curl -X POST "https://<host>/service-management/change-requests/archive/by-filter" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"before": "2026-12-01T00:00:00Z", "states": ["SUCCEEDED", "FAILED"]}'
```

## Configuration

Properties of the service management:

| Property | Default | Meaning |
|---|---|---|
| `service-management.change-requests.resource-management-client-id` | `resource_management` | Keycloak client of the resource management. Only its service account may propose planned changes of resources on behalf of a user. |
| `service-management.change-requests.watchdog-interval-ms` | `60000` | How often the watchdog runs. |
| `service-management.change-requests.execution-grace` | `PT5M` | How long an execution may run before the watchdog looks at it. |
| `service-management.change-requests.execution-timeout` | `PT24H` | Executions that still run after this time fail. `PT0S` switches the timeout off. |

## Approval of changes a device must not decide on

If a change is outside the local autonomy of a device, the device reports it as audit event `ESCALATED` (with the same
`changes`, plus `riskClass`, `reason` and `reasons`). The service management submits a change request with the action
`LOCAL_CHANGE` for it. A person always decides; no policy and no risk class approves it automatically.

1. The device reads the state with its own events (field `changeRequest`).
2. After the approval the change request is *executing*: the device applies exactly the change it asked for, after it
   checked its local conditions again.
3. The device reports the result as audit event with the `changeRequestId`: `LOCAL_CHANGE_APPLIED` completes the change
   request, `LOCAL_ROLLBACK` or `CHANGE_BLOCKED` fails it. Without a report, the execution timeout fails it.

- An approval counts once, for the same service instance and the same values. Anything else a device applies is
  recorded as a local change with a pending review.
- The device can raise the risk class, but not go below the default class. Classes closed to agents are not proposed.
- At most 20 change requests of a device are open per service instance; a change that is already open is not submitted
  again. Such events stay in the change log without a change request.
