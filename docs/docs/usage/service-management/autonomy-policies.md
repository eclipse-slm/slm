# Autonomy Policies

An autonomy policy lets the SLM approve small, well-defined changes automatically — for example a parameter change
proposed by an agent — without asking a human for every single change. Humans approve the *rule* once instead of each
*case* (similar to a "standard change" in ITIL). Every change still goes through the SLM; the policy only decides
whether a human has to approve it before it is executed.

## Concepts

| Term | Meaning |
|---|---|
| Policy | A named envelope for a set of targets (resources and/or service instances). |
| Version | Policies are versioned. A version starts as `DRAFT`, becomes `APPROVED` (immutable from then on), later `SUPERSEDED` by a newer approved version or `REVOKED`. |
| Envelope | The conditions a change must meet to be approved automatically (see below). |
| Autonomy level | Per policy: `PROPOSE_ONLY` (0, every change needs a human), `ENVELOPE` (1, changes within the envelope are approved automatically). |
| Review | An automatically approved change has to be confirmed or reverted by a human within the review window. |

A target can be covered by at most one approved policy. A new policy starts at level `PROPOSE_ONLY`; autonomy has to be
switched on explicitly after approval.

## Envelope

All conditions must hold for an automatic approval:

- **Risk class**: the risk class of the change is at most `maxRiskClass`.
- **Actions**: the action of the change request is listed in `allowedActions` (default: `UPDATE` only, so e.g. an
  `UNDEPLOY` is never approved automatically). Allowed values: `DEPLOY`, `UPDATE`, `UNDEPLOY`, `ROLLOUT`; rollbacks
  follow their own rule and are never approved by a policy.
- **Allowed changes**: the change request contains structured changes (key, old value, new value), and every key is
  listed in `allowedChanges`. Only changes the SLM derived itself count (e.g. `version` with the version ids, or
  `option.<serviceOptionId>` from the service options of the change request); a change the requester only declared
  leads to an escalation. Per key at least one restriction: numeric `min`/`max`, `maxStep` (absolute difference
  between old and new value) or a list of `allowedValues`.
- **Required evidence**: e.g. a test of type `STAGING_TEST` with status `PASSED`. Only evidence recorded by the SLM
  counts, unless the policy sets `acceptRequesterEvidence: true` for that entry (an explicit decision to trust the
  requester's statement).
- **Unknown fields** in a policy are rejected (a typo must not silently drop a restriction).
- **Rate limit**: at most `maxChanges` automatic approvals per target within `window` (ISO-8601 duration, e.g. `PT8H`).
- **No stacking** (default): no automatic approval while an earlier automatic approval on the same target is not yet
  reviewed. Set `allowStacking: true` to allow it.

A policy decides only whether a change is approved automatically, not when it runs: execution windows (e.g. a
production window) are configured on the target.

If a policy covers the target but a condition fails, the change request is escalated to the normal approval and the
reasons are shown on the change request ("why a human has to decide").

## Review and kill switch

- Reviewers listed in `review.notifyUserIds` get a notification (information, not an approval request) for every
  automatic approval, escalation, level change and overdue review.
- If a review is overdue, the SLM lowers the autonomy level to `PROPOSE_ONLY` (`onOverdue: LOWER_TO_PROPOSE_ONLY`,
  default) or only notifies (`NOTIFY_ONLY`).
- Every user may lower the autonomy level at any time (kill switch). Revoking a policy (which also switches autonomy
  off), raising the level and approving policy versions require an approver (currently `slm-admin`, signed in
  as a person: not via API key, never an agent). Agents may not create or change policies.
- Nobody who created or edited a version can approve it (four-eyes principle; can be disabled with
  `service-management.autonomy-policies.require-distinct-approver: false`). The approval names the content hash of the
  version the approver reviewed, so a draft changed in the meantime is not approved.
- A target covered by more than one approved policy (e.g. one for the resource, one for a service instance on it) is
  never approved automatically.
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
    "requiredEvidence": [ { "type": "STAGING_TEST", "status": "PASSED" } ]
  },
  "review": { "window": "PT4H", "onOverdue": "LOWER_TO_PROPOSE_ONLY", "notifyUserIds": ["<keycloak-user-id>"] }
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
| `GET /{policyId}/audit` | audit log |
| `GET /effective?resourceId=…&serviceInstanceId=…` | approved policy covering a target |
| `POST /evaluate` | dry run: would this change be approved automatically, and if not, why (missing `recordedBy` counts as recorded by the SLM, a missing action as `UPDATE`) |
| `GET /schema` | JSON schema of the policy format |

The `contentHash` is the SHA-256 (hex) of the canonical JSON of `spec`: object keys sorted recursively, no whitespace,
UTF-8 without escaping non-ASCII characters, `null` values omitted. Consumers outside the SLM (e.g. a guard on an edge
device) can verify offline which approved version they hold.
