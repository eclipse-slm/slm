# Service rollouts

A **rollout** updates or rolls back many instances of one service offering in a controlled way: a few at a time, and
it stops when too many fail. It is started from the service instances page (bulk action) or via the REST API
(`/services/rollouts`).

- **Modes:** `UPDATE_TO_VERSION` (all target instances to one version), `ROLLBACK_TO_PREVIOUS` (each instance to the
  version it ran before) and `ROLLBACK_TO_VERSION` (all target instances back to one version).
- **Targets:** the selected instances, or all instances of the offering, optionally only those on a given version.
  Instances that are already a target of another active rollout are skipped.
- **`maxParallel`:** how many targets are in progress at the same time (running, or waiting for a production window,
  see below).
- **`maxFailures`:** after this many failed targets (since the last resume) the rollout pauses. It can then be resumed
  or cancelled.

## Change request

A rollout is **one change request** for all its targets. It runs only after the change request was approved (the
approval rules of its risk class apply). A rollback runs without approval if every target meets the rollback rule:
a person may roll back to a version that already ran on the instance, an agent only to the directly previous version.

The targets run as the SLM inside the change request, **on behalf of the person who approved it**. Who created the
rollout stays visible on the change request. If the change request fails while the rollout runs (e.g. the approval
expired or was revoked), the rollout ends as `CANCELLED`.

## States

| Rollout | Meaning |
|---|---|
| `PENDING_APPROVAL` | Waiting for the approval of its change request. |
| `PENDING` / `RUNNING` | Approved; the executor starts targets up to `maxParallel`. |
| `PAUSED` | `maxFailures` reached, a post-deployment check rolled a target back, or paused by a user. No new targets start. |
| `COMPLETED` / `FAILED` | All targets done, without / with failures. |
| `CANCELLED` | Cancelled by a user, or its change request ended. |

| Target | Meaning |
|---|---|
| `PENDING` | Not started yet. |
| `WAITING` | The update / rollback waits for the production window of the instance's resource. |
| `RUNNING` | The job runs (or its post-deployment check is pending). |
| `SUCCEEDED` / `FAILED` | The job and its post-deployment check succeeded / failed. |
| `SKIPPED` | Not changed: already on the version, nothing to roll back to, the change would violate a dependency between service offerings, or the rollout was cancelled. |

## Dependencies between service offerings

When a rollout is planned (preview and create), each target is checked like a single update or rollback (see
[dependencies](./service-offerings.md#updates-rollbacks-and-rollouts)): the dependencies of the version it is changed
to, and the dependents on other offerings it would break. With enforcement `ENFORCE` a target that would violate a
dependency is **skipped** with the violations as message, the other targets are planned as usual. With `WARN` it stays
planned and its message carries the warning. Each target is checked against the instances as they run at planning
time, not against the state after the targets before it.

When a target starts, its update / rollback runs the check again. A violation then (e.g. a dependent was deployed
meanwhile, or an earlier target of the same rollout changed the picture) **fails the target** with the reason; it
counts towards `maxFailures`.

## Production windows

If the resource of a target has a [production window](./production-windows.md) that is closed, the job of the target
waits for it and the target is `WAITING` (the message shows when the next window starts).

- A waiting target **occupies a `maxParallel` slot** like a running one. With `maxParallel` 1, a closed window
  therefore holds back all following targets until it opens.
- When the window opens, the job starts and the target is `RUNNING` as usual.
- The wait is bounded by the **timeout of the window profile** and by the **approval validity of the change request**
  (`approvalValidityHours`, default 72), whichever comes first. A job that times out, is cancelled (e.g. replaced by
  an administrator's rollback) or fails to start counts as a failed target. If the change request itself no longer
  executes (expired approval, autonomy policy switched off), the target is skipped instead: the rollout ends or
  pauses because of its change request, not because of the target.
- **Pause** cancels the waiting jobs of the rollout; their targets are pending again and start anew (with a new check
  of the change request) when the rollout is resumed. **Cancel** cancels them as well and skips their targets. A job
  that is already being started cannot be cancelled; the rollout follows it until it ends.
