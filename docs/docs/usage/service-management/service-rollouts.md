# Service rollouts

A **rollout** updates or rolls back many instances of one service offering in a controlled way: a few at a time, and
it stops when too many fail. It is started in the UI or via the REST API (`/services/rollouts`).

::: info GO TO
Rollouts
:::

**New rollout** starts one for all or some instances of an offering. You can also select instances of one offering under
**Services** and click **Update / roll back**, or click **Roll out version…** on the page of an offering. **Preview** shows
which instances will be changed. The page of a rollout shows its progress and the state of each target; there you pause,
resume or cancel it.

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

When a rollout is planned (preview and create), its targets are checked like single updates or rollbacks (see
[dependencies](./service-offerings.md#updates-rollbacks-and-rollouts)):

- **Dependencies of the new version**, per target, on the target's resource.
- **Dependents the rollout would break**, checked once for the whole rollout against the state **after** it, with
  every planned target on its new version. Example: three instances of an offering are updated from 1.x to 2.0 and an
  agent needs the offering in `>=1.0.0 <2.0.0` anywhere (scope `ANY`). Checked one by one, the first two updates
  look fine because the other instances still run 1.x; only the last one would break the agent, and the rollout would
  stop halfway. Checked as a whole, all three targets are affected.

With enforcement `ENFORCE` every affected target is **skipped** with the violations as message; the other targets
are planned as usual, and skipping the affected ones keeps the dependents fulfilled. This is conservative: all
instances that fulfil a dependent now are skipped, although keeping one of them would be enough, because the planner
does not choose which of them may change. To change the others anyway, roll out in two steps (first a selection that
leaves one fulfilling instance out, later the rest once the dependent no longer needs the old version), or narrow the
target selection. If no target is left, creating the rollout is refused with HTTP 409 (the preview shows the skipped
targets and why). With `WARN` the affected targets
stay planned and their messages carry the warning.

When a target starts, its update / rollback runs the check again as a safety net. With `ENFORCE` a violation then
(e.g. a dependent was deployed after the rollout was planned) **fails the target** with the reason; it counts towards
`maxFailures`.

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
