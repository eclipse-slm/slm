# Target runtime and execution environment per device

Devices differ in what Ansible needs on the target: a current ansible-core (2.17 and later) needs Python 3.8 or newer
on the target, while older devices often have only Python 2.7 or 3.5 - 3.7. One execution environment image therefore
cannot serve every device. SLM solves this in two steps:

1. A **probe** describes every device: its Python interpreters with versions, operating system, architecture and init
   system (submodel `TargetRuntime`).
2. Capabilities and profilers can offer **several images per action** with the requirements a device has to meet for
   each. For every job Resource Management and Service Management pick the first image that fits the target.

Actions without image variants are not affected: they run with their `image` on every device, as before.

## The probe

The default profiler `target-runtime` ([eclipse-slm/slm-pr-ansible-facts](https://github.com/eclipse-slm/slm-pr-ansible-facts),
`profiler-probe.json`) only uses `raw`, so it works without Python on the target. It runs

* by itself whenever a **remote access is added** to a resource (profilers with `"runOn": ["REMOTE_ACCESS_ADDED"]`,
  with the identity of the user who added the remote access),
* on request: `POST /resource-management/resources/{resourceId}/target-runtime/probe`, or in the UI in the actions menu
  of a device under **Capabilities → Profile device (target runtime)** (shown as long as the device is not profiled),
* when a job needs the result and the device is not profiled yet (see below).

Resource Management stores the result in its database and serves it

* as JSON: `GET /resource-management/resources/{resourceId}/target-runtime` (404 if the device was not probed yet),
* as submodel `TargetRuntime` (id `TargetRuntime-<resourceId>`, semantic id
  `https://eclipse-slm.github.io/semantics/target-runtime/1`) in the AAS of the device.

```json
{
  "resourceId": "7b0b8b1e-...",
  "pythonInterpreters": [
    { "path": "/usr/bin/python", "version": "2.7.13" },
    { "path": "/usr/bin/python3", "version": "3.5.3" }
  ],
  "osId": "raspbian", "osVersionId": "9", "osPrettyName": "Raspbian GNU/Linux 9 (stretch)",
  "architecture": "armv7l", "initSystem": "systemd", "systemdVersion": "232",
  "probedAt": "2026-12-21T10:00:00Z"
}
```

Any profiler can deliver the target runtime: Resource Management recognizes the submodel by its semantic id. Profilers
with `runOn` must only read the target; they run without the checks that apply to profiler runs started by users.

## Image variants of an action

An `AnsibleAction` of a capability or profiler can list images with requirements in `images`. The first entry whose
requirements the target meets is used; `image` stays in the definition for SLM versions that do not know `images`.

```json
"DEPLOY": {
  "actionClass": "AnsibleAction",
  "actionType": "DEPLOY",
  "playbook": "deploy.yml",
  "connectionTypes": ["ssh"],
  "image": "ghcr.io/eclipse-slm/ansible-ee-systemd-service:${capability.version}",
  "images": [
    { "image": "ghcr.io/eclipse-slm/ansible-ee-systemd-service:${capability.version}",
      "requires": { "python": [">=3.9"] } },
    { "image": "ghcr.io/eclipse-slm/ansible-ee-systemd-service-legacy:${capability.version}",
      "requires": { "python": ["2.7", ">=3.6,<3.9"] } }
  ]
}
```

Rules of `requires`:

* Every key has to be met. A key holds a list of alternatives, one of which has to match; an alternative is a
  comma-separated list of clauses that all have to hold (`>=3.6,<3.9`).
* A clause is an operator (`==`, `!=`, `>=`, `<=`, `>`, `<`) and a value, or a value alone (`==`). Versions are
  compared numerically; `==` compares only the given parts (`2.7` matches `2.7.18`). Other values are compared without
  regard to case.
* Keys: `python` (met if one of the interpreters of the target matches), `os_id`, `os_version_id`, `architecture`,
  `init_system`, `systemd_version`. A fact the probe could not read is not met. Unknown keys and invalid clauses are
  rejected when the capability or profiler is added (HTTP 400).
* An entry without `requires` fits every profiled target. `${capability.version}` / `${profiler.version}` are replaced
  in `images` like in `image`.

On a cluster the image has to fit all members the job runs on.

## When no image fits

| Situation | Result |
|---|---|
| Action without `images` | Runs with `image`, whether the device is profiled or not. |
| Device not profiled yet | The request is rejected with HTTP 409 ("not profiled"); the probe is started, retry when it is done. Profiler runs skip the device. |
| No entry fits (e.g. only Python 3.5) | HTTP 409 with the requirements and what the device offers. `image` is no fallback. |

This applies to installing and uninstalling capabilities, to cluster jobs and to every job of a service (deploy,
update, rollback, undeploy, post-deployment check).

`GET /resource-management/resources/{resourceId}/capabilities/compatibility` tells for every capability whether it can
run on the device (`status`: `UNCONSTRAINED` / `SELECTED` = compatible, `NOT_PROFILED`, `INCOMPATIBLE`; `image`;
`message`). The UI greys out capabilities that do not fit a device in the device's actions menu and shows the reason as
tooltip ("Capability not compatible with the device" or "Device not profiled yet").
