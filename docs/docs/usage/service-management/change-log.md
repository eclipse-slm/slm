# Change log

Every service instance has a **change log**: an append-only record of what happened to it — every deploy, update,
rollback and undeploy, who or what triggered it, which change request and policy authorised it, and the outcome.
Devices and agents can add their own entries (for example a local change applied on a machine). The log is also
published in the AAS of the service instance as the *ChangeLog* submodel.

## Guarantees

- Entries can only be appended through the SLM. There is no endpoint to change or delete an entry.
- Entries are **hash-chained**: each entry's hash covers the previous hash, its position and its content.
  `GET …/change-log/verify` recomputes the chain and reports whether an entry was changed or removed from the middle.
  This detects accidental corruption and naive edits; it is not a tamper-proof store (whoever can write to the
  database can recompute the chain). Store the head hash elsewhere to detect that the newest entries were removed.
- The SLM writes its entry when the job ends, **also when completing the job failed** (for example a cleanup step after
  an undeploy): the entry then carries the detail `completionError`. If the context of a change request or policy
  cannot be resolved, the entry is written without it and carries `contextError`.
- The actions `DEPLOY`, `UPDATE`, `UNDEPLOY`, `ROLLBACK`, `VERIFICATION`, `LOG_PRUNED` and `ACCESS_CHANGED` (whatever the letter case or separator) are reserved for the SLM. `VERIFICATION` records the outcome of the post-deployment verification of an update (`PASSED`, `FAILED` or `INCONCLUSIVE`, details `passedChecks` and `lastCheckResult`); it is written when the observation window ends, not when it is aborted.
  Entries for an instance the SLM does not know are rejected.
- The actor of an entry a device reported is **the device that submitted it** (type `DEVICE`), the only identity the SLM
  verified. If the device names an agent as the one who acted, that is in the detail `reportedActor`.

## In the UI

Open the page of a service instance (**Services**, click its name) and select the tab **Change log**: the newest entries first
with time, action, who, version change and summary; *Load older entries* pages back, *Verify chain* checks the hash
chain. Failed operations are shown in red.

## REST API

All endpoints are below `/services/instances/{id}/change-log`. A caller sees the log if they may see the instance
(owner groups, also after the undeployment) or are an administrator; an unknown instance is `404` for everyone.

| Request | Meaning |
|---|---|
| `GET ?limit=100&cursor=&order=asc` | One page. `limit` 1–1000 (default 100). `order=asc` returns entries with a sequence greater than `cursor`, oldest first; `order=desc` the newest entries, optionally only those with a sequence smaller than `cursor`. |
| `GET /verify` | `{"valid": true}` if the hash chain is intact. Streamed in chunks, safe for large logs. |

Response headers of the list: `X-Total-Count` (stored entries) and `X-Next-Cursor` (pass it as `cursor` for the next
page; absent on the last page). To walk the whole log, repeat the request with the returned cursor.

## AAS submodel

The submodel shows the **newest entries only** (default 100, `service-management.change-log.submodel-entries`).
`EntryCount` is the total, `EntriesShown` the number embedded, `HeadHash` the hash of the newest entry and
`ChainValid` the result of verifying the complete chain (a successful result is reused for `chain-valid-cache` while the number of entries and the head hash are unchanged, so a change in the middle of the log shows up in the submodel up to that long later; `/verify` always recomputes, and a broken chain is re-checked on every read). Use the REST API to read older entries.

## Retention

All values are configuration properties; set them as environment variables of the service management (e.g. `SERVICE_MANAGEMENT_CHANGE_LOG_RETENTION=180d`).

| Property (`service-management.change-log.…`) | Default | Meaning |
|---|---|---|
| `retention` | 365 days | Entries of a live instance older than this are pruned, but never the newest `min-entries-kept`. Pruning leaves an anchor, so the remaining chain stays verifiable, and adds a `LOG_PRUNED` entry. `0` disables pruning. |
| `min-entries-kept` | 50 | Number of newest entries that are never pruned. |
| `undeployed-retention` | 730 days | Log, AAS and provenance of an undeployed (or never successfully deployed) instance are deleted this long after the undeployment. `0` disables it. |
| `retention-cron` / `undeployed-retention-cron` | `0 30 3 * * *` / `0 45 3 * * *` | When the retention jobs run. |
| `submodel-entries` | 100 | Entries embedded in the AAS submodel. |
| `chain-valid-cache` | 1 minute | How long the AAS submodel reuses a successful verification of an unchanged log. `0` verifies on every read. |
| `append-attempts` | 10 | Attempts of one append when several SLM replicas append to the same log at the same moment. |
| `chunk-size` | 500 | Entries read per database round trip when verifying. |

The audit events a device reported are stored a second time, to recognise events that are sent again. These copies are
deleted with the same `retention`, but not before `service-management.audit-events.max-age` (30 days), and with the log
of an undeployed instance (job `service-management.audit-events.retention-cron`, default `0 0 4 * * *`).

## Notes

- A rollback is recorded with the action `ROLLBACK` and announced as operation type `ROLLBACK`.
- The software nameplate of an offering version and of an instance carries `URIOfTheProduct` as
  `urn:slm:service-offering-version:<id>`; the catalog holds no web address of a product.
