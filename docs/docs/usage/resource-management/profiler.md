# Profiler

## What are profilers?

Profiler have been introduced in Release 1.3.0 of SLM. They are used to gather information about devices registered in
SLM and publish them via AAS submodels registered in AAS of the respective device. Profilers can be added dynamically
via the REST API of the [Resource Management](/docs/usage/common/api#slm-services) (`/resource-management/resources/profiler`, admin role or API key required). Admins can also manage them in
the UI under **Admin → Profilers**.

## Default Profiler
By default, SLM provides the following Profiler. They are imported at startup from their repositories
(`init/profiler.json` of the Resource Management initializer, by repository URL and tag):

| Profiler | Repository | Tag | Result |
|---|---|---|---|
| target-runtime | [eclipse-slm/slm-pr-ansible-facts](https://github.com/eclipse-slm/slm-pr-ansible-facts) (`profiler-probe.json`) | `2.2.0` | Target runtime of the device (Python interpreters, OS, init system), submodel `TargetRuntime`; runs by itself when a remote access is added, see [Target runtime](/docs/usage/resource-management/target-runtime) |
| ansible-facts | [eclipse-slm/slm-pr-ansible-facts](https://github.com/eclipse-slm/slm-pr-ansible-facts) | `2.2.0` | Submodel `AnsibleFacts` with the Ansible facts of the device |
| webcams | [eclipse-slm/slm-pr-webcams](https://github.com/eclipse-slm/slm-pr-webcams) | `2.0.0` | Submodel `Webcams` with the USB webcams of the device |

## How profilers are executed

A profiler is executed by the [Ansible Service](/docs/operations/ansible-service):

* **Definition.** A profiler repository contains `profiler.json` with a fixed `id`, `name`, `playbookContract` and an
  `AnsibleAction` (`playbook`, `connectionTypes`, optional `image` with the placeholder `${profiler.version}`), like
  `capability.json` of a capability. `POST /resources/profiler/import-from-git`
  (`{"repositoryUrl", "branch", "filePath"}`, admins and API key) reads it from a branch or tag, sets `repo` / `ref`
  of the action to the imported repository and tag, replaces `${profiler.version}` with the tag and checks the
  playbook contract; `POST /resources/profiler` stores it (an existing id is updated). Profilers with an unsupported or
  missing `playbookContract` are rejected (HTTP 422).
* **Automatic runs.** Profilers with `"runOn": ["REMOTE_ACCESS_ADDED"]` run by themselves on a resource as soon as a
  remote access is added to it (meant for read-only probes such as `target-runtime`).
* **Image per device.** Like capability actions, the action can list `images` with requirements; each resource gets the
  first fitting image, resources that are not profiled yet or fit no image are skipped (see
  [Target runtime](/docs/usage/resource-management/target-runtime)).
* **Run.** In the UI: **Run all profilers on all devices** in the menu (three dots) of **Devices › All devices**. Via the API:
  `POST /resources/profiler/{id}/execute` (or `/execute` for all profilers) starts **one job per resource**
  that has an address and a remote access matching the profiler's `connectionTypes`. The job targets this resource:
  the host is in the inventory group of its connection type (e.g. `ssh`) with the host variable `resource_id`, and
  `slm.resource_ids` contains the resource id.
* **Result.** The playbook returns AAS submodels (AAS V3 JSON) with `set_stats`:
  ```yaml
  - ansible.builtin.set_stats:
      data:
        profiler_submodels: { "{{ resource_id }}": [ "{{ submodel }}" ] }
  ```
  When the job succeeded, Resource Management creates or replaces each submodel in the submodel repository and adds it
  to the AAS of the resource. Only submodels of the job's resource are accepted, the submodel id must be
  `<idShort>-<resourceId>` and the submodels Resource Management maintains itself (`Nameplate`, `PlatformResources`,
  `DeviceInfo`, `AssetInterfacesDescription`, `TargetRuntime`) cannot be replaced. A submodel with the semantic id of the
  target runtime is stored in the database of Resource Management instead. Failed jobs keep the previous results. The result of a job is limited to 1 MiB.
* Profiler playbooks follow the [playbook contract](/docs/development/playbook-migration): no access to Consul, Vault or
  the AAS servers, no run-time installation of collections or roles (a profiler that needs more than `ansible.builtin`
  brings its own execution environment image, built from `execution-environment/` of its repository).
