# Autonomy Policies

An autonomy policy lets the SLM approve small, well-defined changes automatically — for example a parameter change
proposed by an agent — without asking a human for every single change. Humans approve the *rule* once instead of each
*case* (similar to a "standard change" in ITIL). Every change still goes through the SLM; the policy only decides
whether a human has to approve it before it is executed.

## Concepts

| Term | Meaning |
|---|---|
| Policy | A named envelope for a set of targets (resources, service instances and/or service offerings, see [Scope](#scope)). |
| Version | Policies are versioned. A version starts as `DRAFT`, becomes `APPROVED` (immutable from then on), later `SUPERSEDED` by a newer approved version or `REVOKED`. |
| Envelope | The conditions a change must meet to be approved automatically (see below). |
| Autonomy level | Per policy: `PROPOSE_ONLY` (0, every change needs a human), `ENVELOPE` (1, changes within the envelope are approved automatically). A global level is the upper bound for all policies. |
| Review | An automatically approved change has to be confirmed or reverted by a human within the review window. |

A policy applies to every change request on a covered target, whoever submitted it: a change request of a person
inside the envelope is approved by the policy as well, so no second person has to approve it (the review window still
applies). This also holds when the person is the one who approved the policy: the requester is not compared with the
policy's approver, so such a change is seen by nobody else before it runs (only in the review); the envelope itself
was agreed by two persons through the four-eyes rule on the policy, unless `require-distinct-approver` is switched off.
Automatic approvals of persons and agents count against the same rate limit and stacking rule of the target. A change of a person
that the policy does not approve takes the normal way of its risk class, without policy reasons (a class that approves
by itself still does). For agents and service accounts the policy decides on a covered target: outside the envelope
the change request goes to people and shows the reasons, even in a class that would approve by itself.

A target can be covered by at most one approved policy. A new policy starts at level `PROPOSE_ONLY`; autonomy has to be
switched on explicitly after approval.

## Scope

`scope` names the targets of a policy with three lists of ids; a change is covered if any of them lists its target:

| Field | Covers |
|---|---|
| `resourceIds` | changes on the resource (or cluster) and on every service instance running on it |
| `serviceInstanceIds` | changes on that service instance |
| `serviceOfferingIds` | changes on every service instance of the offering (whatever version it runs) and deployments of the offering |

For a service instance the SLM takes its resource and its offering from the instance itself, for change requests, the
dry run, `GET /effective` and devices alike.

**A policy that ships with a service offering** (so that a new policy version comes with a new offering version and is
rolled out and back with it) is scoped by `serviceOfferingIds`: the offering id is known before deployment, while
instance ids exist only afterwards.

**Deployments on any resource.** An offering scope also covers a `DEPLOY` of the offering, on **any** resource. A
policy cannot restrict that by resource: the lists of a scope widen it (any listed id covers), they do not narrow
each other. To bound it, leave `DEPLOY` out of `allowedActions` (the default allows `UPDATE` only), or use a separate
policy for deployments scoped by `resourceIds` (and keep `DEPLOY` out of the offering policy).

**Counting.** The scope widens which targets a policy applies to, not how its limits are counted. The rate limit and
the no-stacking rule count the change requests on the resource **and** on the service instance of a change, never
all instances of an offering together. A change request on an instance has the instance's resource as its target
resource, so instances on the same resource (or cluster) share the count: with `maxChanges: 2`, two automatic
approvals on instances A and B on one resource exhaust the limit for both, and with no stacking an unreviewed
automatic approval on A blocks one on B. Instances of the same offering on other resources are counted separately.
The automatic approval on the change request and the audit entry `AUTO_APPROVED` name the content hash of the policy version that decided.

**Rollouts.** A rollout change request has no single target; it names its offering and all its targets. It is
evaluated against the policy covering its offering, and approved automatically only if all of the following hold:

- the envelope allows `ROLLOUT` and sets `maxTargets`, and the rollout has at most `maxTargets` targets. Without
  `maxTargets` no rollout is approved automatically (opt-in);
- that policy alone covers every affected instance and resource (for the affected resources, the offering of the
  rollout counts). A target that another approved policy covers too (e.g. by its resource) escalates the rollout to
  people;
- the change of **every** target would be approved on its own. Per target the rollout is checked as a single change
  of that instance: an update to a version is the action `UPDATE` with the SLM-recorded change `version` from the
  instance's current version to the target version (so `allowedActions` must contain `UPDATE`, and `allowedChanges`
  must allow the target version, e.g. `allowedValues` with its id); the risk class, `requiredEvidence`, the rate limit
  and the no-stacking rule apply per target.

A rollout back to a version (`ROLLBACK_TO_PREVIOUS`, `ROLLBACK_TO_VERSION`) is a `ROLLBACK` on each target, and a
policy never approves a rollback (see Actions). Such a rollout is approved without a person only by the rollback rule
of the change requests, which allows an agent only the directly previous version of each target; otherwise people
decide. A rollout of an offering that no policy covers by offering is never approved by a policy.

The risk class of a rollout change request is the default risk class of the change control settings (the rollout
does not set one), and it applies to every target: with a `maxRiskClass` below it, no rollout is approved
automatically. Evidence on the rollout change request would count for every target, but a rollout records none, so
a policy with `requiredEvidence` escalates every rollout to people.

The rate limit and the no-stacking rule look at each target as for a single change (its resource and instance). The
rate limit counts every instance a rollout changes on a resource, both within the rollout and afterwards: with
`maxChanges: 1` a rollout with two instances on the same resource needs a person. The no-stacking rule treats the
rollout as one change with one review; until it is reviewed, it blocks further automatic approvals on all its targets.

**Firmware updates.** Firmware has an action of its own, `FIRMWARE_UPDATE`, for a single update and for a rollout over
several devices. A policy that allows `UPDATE` or `ROLLOUT` never approves firmware. A firmware update is approved
automatically only if all of the following hold:

- the devices are listed in `scope.resourceIds`; one policy has to list **all** devices of the change request, also
  those that are not under change control themselves. Policies cannot be scoped by device type, so a new device is
  covered only after a person has approved a policy version that lists it;
- `allowedActions` contains `FIRMWARE_UPDATE`, and `allowedChanges` has the key `firmware` with `maxVersionJump`:
  `PATCH` (1.2.3 to 1.2.4), `MINOR` (also 1.3.0) or `MAJOR` (also 2.0.0). `allowedValues` can restrict it further to
  certain versions;
- for more than one device, `maxTargets` is set and not exceeded (it also limits rollouts of services of this policy);
- the other conditions of the envelope (risk class, evidence, rate limit, no stacking) hold for every device. The SLM
  records no evidence for firmware, so a policy with `requiredEvidence` sends every firmware update to people.

The versions compared are the one the SLM has stored for the device and the one stated by the software nameplate of
the firmware. People always decide on downgrades, on the same version, on pre-releases (e.g. `1.3.0-rc.1`), and if a
version is unknown or not of the form `major.minor.patch` (minor and patch may be missing, a leading `v` is fine). The
limit is only as reliable as the version in the nameplate: the SLM does not compare it with the firmware file.

A single firmware update (not a rollout) needs two change requests, one to prepare and one to activate it. Both count
for the rate limit, and with no stacking the second one waits for a person until the first one is reviewed.

If a policy lists only some of the devices, or several policies list them, people decide on the whole change request.
If no policy lists any of them, the risk class decides as without policies.

**Versions.** The key `version` needs `allowedValues` with the ids of the allowed versions; a policy without them is
refused. An older version can be listed too: going back to it by an `UPDATE` is not a rollback for the policy.

The policy allows a listed version only with the content it had when the draft was saved. As long as a version is not in
use, the developers of its vendor (persons or agents), the API key or a Git repository can still change it. So the SLM
records the content hash of every listed version when a draft is saved, and compares it:

- on approval of the policy: if the content of a listed version has changed since the draft was saved, or the version was
  created or deleted in between, the approval is refused (409). Check the versions and save the draft again;
- on every change request (update, deployment and every target of a rollout) and in the dry run: if the content has
  changed since, the policy does not approve the change, whoever changed the version. The change request of an agent or
  service account goes to people, with the reason; the one of a person takes the normal way of its risk class.

To allow the changed content, or a version that did not exist yet when the policy was approved, save and approve a new
policy version. The same applies to policies with `version` that were approved before the SLM recorded the content.
Create a version completely, including its uploaded file, before you list it in a policy.

:::caution
Whoever approves a policy approves the content of the versions it lists. The SLM makes sure that this content runs, but
the policy shows only the version ids: look at the versions before you approve, in particular at versions created by an
agent.
:::

`serviceOfferingIds` is optional. An empty list is left out of the canonical JSON, so policies without it keep their
content hash.

**Overlaps.** Approving a policy is refused if another approved policy lists the same resource, the same service
instance or the same service offering. Overlaps between kinds (an offering or a resource and a service instance of that
offering or on that resource) are not checked on approval, because they depend on the deployments at the time of the
change. They are handled when a change is evaluated: a target covered by more than one approved policy is never
approved automatically, and `GET /effective` returns no content for it.

## Envelope

All conditions must hold for an automatic approval:

- **Risk class**: the risk class of the change is at most `maxRiskClass`, and the risk class needs a single approval.
  A policy is approved by one person, so it never stands in for the approvals of several: a change of a class that
  needs two or more approvals always goes to people.
- **Actions**: the action of the change request is listed in `allowedActions` (default: `UPDATE` only, so e.g. an
  `UNDEPLOY` is never approved automatically). Allowed values: `DEPLOY`, `UPDATE`, `UNDEPLOY`, `ROLLOUT`, `FIRMWARE_UPDATE`; rollbacks
  follow their own rule and are never approved by a policy. A rollout needs `ROLLOUT` and, for its targets, `UPDATE`
  (see Rollouts).
- **Max. targets** (`maxTargets`, optional, at least 1): the most service instances or devices a rollout may change to be
  approved automatically. Absent: rollouts are never approved automatically. Single changes are not affected.
- **Allowed changes**: the change request contains structured changes (key, old value, new value), and every key is
  listed in `allowedChanges`. Only changes the SLM derived itself count (e.g. `version` with the version ids, or
  `option.<serviceOptionId>` from the service options of the change request); a change the requester only declared
  leads to an escalation. For an option of an existing instance the old value is the one installed now. Per key at least one restriction: numeric `min`/`max`, `maxStep` (absolute difference
  between old and new value) or a list of `allowedValues`. The key `firmware` needs `maxVersionJump` instead of the
  numeric limits (see Firmware updates).
- **Required evidence**: only evidence recorded by the SLM counts, unless the policy sets
  `acceptRequesterEvidence: true` for that entry (an explicit decision to trust the requester's statement, e.g. for a
  test of type `STAGING_TEST`). The SLM records `POST_DEPLOYMENT_CHECK`, see
  [Evidence recorded by the SLM](#evidence-recorded-by-the-slm).
- **Unknown fields** in a policy are rejected (a typo must not silently drop a restriction).
- **Rate limit**: at most `maxChanges` automatic approvals per target within `window` (ISO-8601 duration, e.g. `PT8H`). Every automatic
  approval counts, whichever policy made it (revoking and recreating a policy does not reset the count), and for every target
  of the change request, including the further affected resources and instances of a rollout.
- **No stacking** (default): no automatic approval while an earlier automatic approval on the same target is not yet
  reviewed. Set `allowStacking: true` to allow it.

A policy decides only whether a change is approved automatically, not when it runs: execution windows (e.g. a
production window) are configured on the target.

If a policy covers the target but a condition fails, the change request of an agent or service account is escalated
to the normal approval and the reasons are shown on the change request ("why a human has to decide").

### Evidence recorded by the SLM

When an `UPDATE` or `DEPLOY` change request is submitted, the SLM looks for the newest update to the same version,
**on any service instance**, whose post-deployment check ended, and adds its result as evidence of type
`POST_DEPLOYMENT_CHECK` with status `PASSED` or `FAILED`. The run only counts if

- the content of the version is still the same (content hash), and
- the options the change request sets had the same values in that run (secret values are not compared).

So a policy can require that a change ran on a test instance before: update the test instance first, wait until its
observation window has ended, then propose the same change for the production instance. The offering version needs a
post-deployment check; only updates are checked, not the first deployment of an instance. All other options and the
device may differ between the two instances, and it does not matter whose instance it was: if this is not enough for a
target, keep a human in the loop. Without such a run there is no evidence, and a policy that requires it escalates.

## Review and kill switches

- Reviewers listed in `review.notifyUserIds` get a notification (information, not an approval request) for every
  automatic approval, escalation, level change and overdue review.
- If a review is overdue, the SLM lowers the autonomy level to `PROPOSE_ONLY` (`onOverdue: LOWER_TO_PROPOSE_ONLY`,
  default) or only notifies (`NOTIFY_ONLY`). This happens once per change request. As long as the review stays open, the
  reviewers are reminded every 24 hours (`service-management.autonomy-policies.review-reminder-interval`, ISO-8601
  duration, `PT0S` switches reminders off). A reminder does not lower the level again: whoever raised it in the
  meantime decided so knowing about the open review.
- Every user may lower the autonomy level of a policy at any time (kill switch); a device may not (see
  [Access for devices](#access-for-devices)). Revoking a policy (which also switches
  autonomy off), raising the level and approving policy versions require a person who may approve: an `slm-admin`,
  or an approver of the highest risk class the policy approves automatically. Never via API key and never an agent
  (role `slm-agent` or `slm-device`, a service account or a configured agent client, the same rules as for change
  requests). Agents may not create or change policies.
  Like for a single change request, an approver of the risk class also needs access to the targets: read access to every
  resource and service instance in the scope and to the resources these instances run on. Otherwise (also if a target no
  longer exists) the decision needs an `slm-admin`. A policy whose scope contains service offerings acts on any resource
  the offering is deployed to, so only an `slm-admin` decides on it.
- **Global kill switch**: every user (not a device) may set the global autonomy level to `PROPOSE_ONLY` (UI: "Switch off all
  autonomy"). Then no policy approves a change automatically, whatever its own level; the levels of the policies stay
  as they are. Only a signed-in `slm-admin` switches it on again. Every
  change of the global level is reported to the `slm-admin` users and to the reviewers of all policies; the button
  "History" at the top of the page shows who changed it, when and why. Rollbacks of agents to the directly previous version
  are not policy approvals: they follow the rollback rule of the change requests (daily limit per service instance)
  and keep running, so an agent can still undo its last change.
- Kill switches also act on changes that were approved by a policy but have not started yet (e.g. with
  `executeOnApproval: false`, or a job waiting for a production window): if the policy level or the global level was
  lowered, or the policy was revoked, in the meantime, the change request fails before its start with the reason. A
  person has to approve a new change request. Approvals by persons and the rollback rule are not affected. A new
  version of the policy does not cancel approvals of the previous one: to stop them, lower the level or revoke.
- Nobody who created or edited a version can approve it (four-eyes principle; can be disabled with
  `service-management.autonomy-policies.require-distinct-approver: false`). A draft written with an API key does not
  count as the work of a second person: the policy is the decision of the one approver. The approval names the content hash of the
  version the approver reviewed, so a draft changed in the meantime is not approved.
- A target covered by more than one approved policy (e.g. one for the resource or the offering, one for a service
  instance on it or of it) is never approved automatically (see [Scope](#scope)).
- Every action is recorded in an append-only audit log per policy. Decisions on change requests refer to the change
  request by id; what was changed is recorded there, not copied into the audit log.

## Example

```json
{
  "name": "Parameter tuning line 1",
  "scope": { "resourceIds": ["<resource-id>"] },
  "envelope": {
    "maxRiskClass": 1,
    "allowedActions": ["UPDATE"],
    "allowedChanges": [ { "key": "option.<service-option-id>", "min": 2, "max": 10 } ],
    "rateLimit": { "maxChanges": 2, "window": "PT8H" },
    "requiredEvidence": [ { "type": "POST_DEPLOYMENT_CHECK", "status": "PASSED" } ]
  },
  "review": { "window": "PT4H", "onOverdue": "LOWER_TO_PROPOSE_ONLY", "notifyUserIds": ["<keycloak-user-id>"] }
}
```

A policy for firmware patches of two devices, single or in one rollout:

```json
{
  "name": "Firmware patches line 1",
  "scope": { "resourceIds": ["<device-1>", "<device-2>"] },
  "envelope": {
    "maxRiskClass": 1,
    "allowedActions": ["FIRMWARE_UPDATE"],
    "allowedChanges": [ { "key": "firmware", "maxVersionJump": "PATCH" } ],
    "maxTargets": 2,
    "rateLimit": { "maxChanges": 2, "window": "P7D" }
  },
  "review": { "window": "PT24H" }
}
```

## API

Base path `/service-management/autonomy-policies` (tag "Autonomy Policies" in the OpenAPI spec):

| Method and path | Purpose |
|---|---|
| `GET /`, `POST /` | list latest versions, create a policy (version 1 as draft) |
| `PUT /{policyId}/draft` | update the draft or create a new draft version |
| `POST /{policyId}/versions/{version}/approve?contentHash=…`, `POST /{policyId}/revoke` | approve a draft (hash of the reviewed version), revoke the approved version |
| `GET /{policyId}/versions[/{version}]` | versions (policy JSON with `contentHash`) |
| `GET`/`PUT /{policyId}/autonomy-level` | read or switch the autonomy level |
| `GET`/`PUT /global-autonomy-level` | read or switch the global autonomy level (`PROPOSE_ONLY` = global kill switch); its audit log is `GET /00000000-0000-0000-0000-000000000000/audit` |
| `GET /{policyId}/audit` | audit log |
| `GET /effective?resourceId=…&serviceInstanceId=…` | approved policy covering a target (for an instance also via its resource and offering) |
| `POST /evaluate` | dry run with the same checks as for a change request (envelope, levels, single-approval risk classes): would this change be approved automatically, and if not, why (missing `recordedBy` counts as recorded by the SLM, a missing action as `UPDATE`; the resource and offering of a target instance are taken from the instance, `targetServiceOfferingId` names the offering of a deployment) |
| `GET /schema` | JSON schema of the policy format |

### Access for devices

A device (e.g. the local guard on an edge device) authenticates with the Keycloak client of its service instance
`slm-service-<service instance id>` (deployment variables `SLM_CLIENT_ID` / `SLM_CLIENT_SECRET`, see
[Service Offerings](/docs/usage/service-management/service-offerings)). Its token carries the realm role `slm-device` and the claim `azp` =
`slm-service-<service instance id>`, which binds it to that instance. A device may only read:

| Method and path | Allowed for a device |
|---|---|
| `GET /effective?serviceInstanceId=<id>` | only for its own instance, without `resourceId` |
| `GET /{policyId}/versions/{version}` | only if that version covers its instance: lists the instance, the resource it runs on or its service offering |
| `GET /{policyId}/autonomy-level` | only if the policy covers its instance (the approved version, or the latest version if none is approved) |

A device does not change the autonomy level, not even to lower it. It stops autonomy locally, with its own emergency
stop on the device. The level belongs to the policy and acts on every resource and service instance the policy covers;
lowering it for all of them is done by a person in the SLM (kill switch above).

A policy covers the device's instance if its scope lists the instance, the resource the instance runs on or the
service offering of the instance (taken by the SLM from the instance). A policy shipped with an offering should be
scoped by the offering id, so that every device running the offering sees it.

For a device, a `204 No Content` from `GET /effective` means "unknown", not "no restriction": more than one covering
policy (e.g. one for the offering and one for the instance) also gives no content. A guard must then behave
restrictively (e.g. as with `PROPOSE_ONLY`: block or escalate changes instead of applying them).

Every other request of a device gets 403: listing, creating, changing, approving or revoking policies, switching the
autonomy level of a policy (`PUT /{policyId}/autonomy-level`, also to lower it), the global
autonomy level (also the global kill switch), the audit log, the dry run and the schema. A token with the role
`slm-device` that is not issued to an instance's own client may do nothing; the role `slm-device` wins over
`slm-user`. Only policies covering its own instance are visible to the device; a policy for another offering, another
resource or another instance is not. Persons and API keys keep the access described above.

The `contentHash` is the SHA-256 (hex) of the canonical JSON of `spec`: object keys sorted recursively, no whitespace,
UTF-8 without escaping non-ASCII characters, `null` values omitted, and an empty `scope.serviceOfferingIds` omitted
(the SLM never serves it empty). Consumers outside the SLM (e.g. a guard on an edge
device) can verify offline which approved version they hold.
