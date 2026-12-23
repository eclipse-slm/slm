# Capabilities

A **capability** describes something a resource can do or have, and how to get it there. Capabilities are defined
centrally and installed on individual resources. Each capability consists of a set of **actions**; every action runs an
Ansible playbook from a Git repository as a job of the [Ansible Service](/docs/getting-started/architecture#ansible-service-job-execution).

There are two classes of capabilities:

| `capabilityClass` | Purpose | Examples |
|---|---|---|
| `DeploymentCapability` | Makes a resource a target for service deployments. Declares which deployment types it can handle. | Docker, K3s, CODESYS |
| `BaseConfigurationCapability` | Configures a resource without enabling deployments. | Base configuration, self description service |

## Default capabilities

After installation, a new SLM instance has no capabilities. At startup the `Resource Management` initializer
(`resource-management-init`) imports the officially supported capabilities listed in `init/capabilities.json`. The file
contains references to the capability repositories, each imported like an
[import by repository URL and tag](#import-a-capability-from-its-repository):

```json
[
  { "repositoryUrl": "https://github.com/eclipse-slm/slm-dc-docker", "ref": "1.1.1" },
  { "repositoryUrl": "https://github.com/eclipse-slm/slm-cc-base", "ref": "1.1.0", "filePath": "capability.json" }
]
```

`filePath` is optional (default `capability.json`). Inline capability definitions (the full JSON of a capability, as in
`POST /resources/capabilities`) are allowed in the same file, e.g. for development. A capability whose id already exists
is updated, so a new release with new tags updates the capabilities. If an entry fails (repository or Resource
Management not reachable, file missing, rejected definition), the other entries continue, the error is logged and the
failed entries are retried every `slm.capabilities.init.retry-interval` (default `10m`) until all succeeded.

| Name | Class | Repository |
|---|---|---|
| Docker | Deployment | [slm-dc-docker](https://github.com/eclipse-slm/slm-dc-docker) |
| Portainer | Deployment | [slm-dc-docker-portainer](https://github.com/eclipse-slm/slm-dc-docker-portainer) |
| K3s-single | Deployment | [slm-dc-k3s-single](https://github.com/eclipse-slm/slm-dc-k3s-single) |
| Docker Swarm | Deployment, cluster | [slm-dc-docker-swarm](https://github.com/eclipse-slm/slm-dc-docker-swarm) |
| K3s | Deployment, cluster | [slm-dc-k3s](https://github.com/eclipse-slm/slm-dc-k3s) |
| Kubernetes | Deployment, cluster | [slm-dc-k8s](https://github.com/eclipse-slm/slm-dc-k8s) |
| CODESYS | Deployment | [slm-dc-codesys](https://github.com/eclipse-slm/slm-dc-codesys) |
| Base-Config | Base configuration | [slm-cc-base](https://github.com/eclipse-slm/slm-cc-base) |
| Self Description Service | Base configuration | [ansible-role-resource-self-description-service](https://github.com/eclipse-slm/ansible-role-resource-self-description-service) |
| Systemd Service | Deployment | [slm-dc-systemd-service](https://github.com/eclipse-slm/slm-dc-systemd-service) (services as file archive with a systemd unit; one image for Python ≥ 3.9 and one for Python 2.7 / 3.6 - 3.8, see [Target runtime](/docs/usage/resource-management/target-runtime)) |

Administrators can view and manage all capabilities in the UI
under **Admin → Capabilities**. If the default capabilities are missing, see
[Troubleshooting](/docs/operations/troubleshooting#default-deployment-capabilities-are-missing).

### Installations without internet access

The references point to `https://github.com/eclipse-slm/...`. Without access to GitHub, either

* mirror the repositories (with their tags) and rewrite the URLs with `slm.capabilities.init.repository-url-rewrites` of
  the initializer (environment variable `SLM_CAPABILITIES_INIT_REPOSITORYURLREWRITES`), a comma-separated list of
  `<prefix>=<replacement>`, e.g. `https://github.com/eclipse-slm/=https://git.internal/mirror/eclipse-slm/` (the longest
  matching prefix wins), or
* mount an own `capabilities.json` into the initializer (init directory `RESOURCEMANAGEMENT_INITDIRECTORIES`, default
  `/init/`).

Resource Management clones the repository for the import and the Ansible Service clones it again for every job (the
rewritten URL is stored in the actions): both need access to the mirror over https. The execution environment images
(`ghcr.io/eclipse-slm/ansible-ee-*`) are not rewritten; provide them in a registry reachable by the Docker host (see
[Ansible Service](/docs/operations/ansible-service)).

## Install a capability on a resource

::: info GO TO
Devices > All devices
:::

Open the actions menu (three dots) of a device, select **Capabilities** and then **Install …**. Entries that cannot be
used on the device are greyed out and show the reason. Installation runs as a job (see **Jobs**). After the job has
finished successfully, the capability is listed in the column **Capabilities** of the device and in the tab
**Capabilities** of its page. There, or in the same menu with **Uninstall …**, you remove it again. A step-by-step
example is part of the [First Steps](/docs/getting-started/first-steps/step2-install-deployment-capability).

To install a capability on several devices, select them in the list and click **Install capability**, see
[Change several devices at once](./devices#change-several-devices-at-once).

Capabilities whose install action is marked as `skipable` can also be **linked without installation**
(**Register … (skip install)** in the menu) – useful when the
software (e.g. Docker) is already present on the resource.

### Lifecycle of an installed capability

![Capability state machine](/img/model/Capability_State-Machine.svg)

## Import a capability from its repository

A capability whose repository contains a `capability.json` is imported by repository URL and tag: in the UI with
**Admin → Capabilities → Add capability → Import** (repository URL, tag or branch; the file path is optional under
*Advanced*), or with `POST /resources/capabilities/import-from-git`
(`{"repositoryUrl": "...", "branch": "1.1.0", "filePath": "capability.json"}`, `branch` takes a branch or a tag) followed
by `POST /resources/capabilities` with the returned definition. The import

* requires a fixed `id` in the definition: importing a new tag of the same capability updates it,
* sets `repo` and `ref` of every action without them to the repository URL and tag and replaces `${capability.version}`
  in `image` with the tag,
* checks the [playbook contract](#compatibility-playbook-contract).

The format of `capability.json` is described in
[Playbook authors](/docs/development/playbook-migration#capability-definition-capability-json).

## Capability definition

Capabilities are JSON documents. The following example is the Docker capability (shortened):

```json
{
  "id": "08c5b8de-5d4a-4116-a73f-1d1f616c7c70",
  "capabilityClass": "DeploymentCapability",
  "name": "Docker",
  "logo": "mdi-docker",
  "playbookContract": "1.0",
  "type": ["SETUP", "DEPLOY"],
  "actions": {
    "INSTALL": {
      "actionClass": "AnsibleAction",
      "actionType": "INSTALL",
      "repo": "https://github.com/eclipse-slm/slm-dc-docker",
      "ref": "1.1.1",
      "image": "ghcr.io/eclipse-slm/ansible-ee-docker:1.1.1",
      "playbook": "install.yml",
      "connectionTypes": ["ssh", "WinSsh"],
      "skipable": true
    },
    "UNINSTALL": { "actionClass": "AnsibleAction", "actionType": "UNINSTALL", "repo": "...", "ref": "1.1.1", "image": "...", "playbook": "uninstall.yml" },
    "DEPLOY":    { "actionClass": "AnsibleAction", "actionType": "DEPLOY",    "repo": "...", "ref": "1.1.1", "image": "...", "playbook": "deploy.yml" },
    "UNDEPLOY":  { "actionClass": "AnsibleAction", "actionType": "UNDEPLOY",  "repo": "...", "ref": "1.1.1", "image": "...", "playbook": "undeploy.yml" },
    "UPDATE":    { "actionClass": "AnsibleAction", "actionType": "UPDATE",    "repo": "...", "ref": "1.1.1", "image": "...", "playbook": "deploy.yml" }
  },
  "supportedDeploymentTypes": ["DOCKER_CONTAINER", "DOCKER_COMPOSE"],
  "clusterMemberTypes": []
}
```

### Fields

| Field | Description |
|---|---|
| `id` | UUID of the capability. |
| `capabilityClass` | `DeploymentCapability` or `BaseConfigurationCapability`. |
| `name`, `logo` | Display name and icon ([Material Design Icons](https://pictogrammers.com/library/mdi/) name). |
| `playbookContract` | Playbook contract the playbooks were written for, see [below](#compatibility-playbook-contract). |
| `type` | Capability types, which determine the expected actions: `SETUP` (`INSTALL`, `UNINSTALL`), `DEPLOY` (`DEPLOY`, `UNDEPLOY`), `SCALE` (`SCALE_UP`, `SCALE_DOWN`), `VM` (`CREATE_VM`, `DELETE_VM`). |
| `actions` | Map of action type → action. Additional action types: `UPDATE`, `RUN`. |
| `supportedDeploymentTypes` | Deployment types of service offerings this capability can deploy: `DOCKER_CONTAINER`, `DOCKER_COMPOSE`, `KUBERNETES`, `CODESYS`. |
| `clusterMemberTypes` | Member roles for cluster capabilities, see [Clusters](./clusters). |

### Action fields

Every action has the `actionClass` `AnsibleAction` and runs the playbook `playbook` from the Git repository `repo` at
`ref` (branch, tag or commit) inside the container image `image`:

| Field | Description |
|---|---|
| `actionType` | One of the action types above (uppercase). |
| `repo`, `ref`, `playbook` | Git repository, branch / tag / commit and playbook to run. Pin releases by tag. In `capability.json` `repo` and `ref` can be omitted; the import sets them to the repository URL and tag. |
| `image` | Execution environment image. Must start with an allowed prefix (default `ghcr.io/eclipse-slm/`). Without `image` the bare base image is used, which contains no collections or roles. |
| `images` | Optional: several images with the requirements a target has to meet for each (`[{"image", "requires": {"python": [">=3.9"]}}]`); the first fitting entry is used. See [Target runtime](/docs/usage/resource-management/target-runtime). |
| `connectionTypes` | Connection types of the resource the action can run on (`ssh`, `WinSsh`, `winrm`, `http`, `tcp`, case-insensitive). |
| `configParameters` | Parameters requested from the user before the capability is installed (`INSTALL` action). The playbooks read them as `slm.service_meta.<name>`, those with `"secret": true` as `slm_secrets.capability.<name>`, see [Playbook authors](/docs/development/playbook-migration#parameters-of-the-installation). |
| `secretRefs` | List of Vault secrets (`name`, `engine`, `path`), available in the playbook as `slm_secrets.refs.<name>`. |
| `repoCredentialRef` | Vault secret (`engine`, `path`) with the credentials for a private `repo`. |
| `timeoutMinutes`, `resources` | Job timeout and container limits (cpus, memory). |
| `skipable` | The action can be skipped, e.g. to link a capability that is already installed. |
| `issueResourceCertificate` | Resource Management issues a certificate for the resource and passes it as `slm_secrets.params.resource_certificate` / `resource_private_key`. |
| `issueResourceClientCredentials` | Resource Management creates a confidential Keycloak client `slm-resource-<resourceId>` in realm `fabos` (service account only, access tokens with audience `basyx`), or regenerates its secret if it exists, and passes the credentials as `slm_secrets.params.resource_client_id` / `resource_client_secret`. The client is deleted when the resource is deleted or the last capability with this flag is uninstalled from it. |

`issueResourceCertificate` and `issueResourceClientCredentials` are set on the `INSTALL` action; if issuing fails, the
install job is not started and the capability job fails.

How playbooks must be written: [Playbook authors](/docs/development/playbook-migration).

### Compatibility (playbook contract)

A capability with Ansible actions declares the playbook contract its playbooks were written for
(`"playbookContract": "1.0"`). Resource Management accepts it only if it is compatible with the contract of the SLM
version (same major version, minor version not greater); otherwise adding, importing or initializing the capability
fails with HTTP 422 and a message that names both versions, e.g.
`Capability 'Docker' declares no playbookContract; this SLM supports playbook contract 1.x (up to 1.0)`. SLM 1.5.0
supports contract 1.0; capabilities of SLM ≤ 1.4 (AWX) have no contract and must be migrated, see
[Playbook authors](/docs/development/playbook-migration#contract-version).

### Execution environment

Jobs install nothing at start. Actions without `image` run in the default image (the bare base image
`ghcr.io/eclipse-slm/slm-ansible-service/ee-base:1.0.0`). If a playbook needs collections, roles or Python packages, the capability
repository builds its own image as described in
[Playbook authors](/docs/development/playbook-migration#add-a-capability-image) and the actions reference it as `image`
(tag = capability tag). If the devices need different images (e.g. an older ansible-core for old Python versions), the
actions list them in `images`, see [Target runtime](/docs/usage/resource-management/target-runtime).

## Add a capability via API

Capabilities with a `capability.json` in their repository are best
[imported from the repository](#import-a-capability-from-its-repository). A complete definition (with explicit `repo`,
`ref` and `image` tag) can also be added with `POST /resources/capabilities` of the Resource Management (admin role or
API key required):

```sh
curl --request POST \
  --url https://<host>/resource-management/resources/capabilities \
  --header 'Authorization: Bearer <access_token>' \
  --header 'Content-Type: application/json' \
  --data @my-capability.json
```

See [API](/docs/usage/common/api#authentication) for how to obtain a token.

If a capability is located in a private Git repository, the credentials are read from Vault. Store username and
password (or token) in a Vault KV secret and reference it for each action:

```json
"INSTALL": {
  "actionClass": "AnsibleAction",
  "actionType": "INSTALL",
  "repo": "https://my-private-git-repo/slm-dc-private",
  "ref": "main",
  "playbook": "install.yml",
  "repoCredentialRef": { "engine": "<vault-engine>", "path": "<path-of-the-secret>" }
}
```

## Write your own capability

A capability is a Git repository with Ansible playbooks – one per action – plus a `capability.json`, optionally with its
own execution environment image. Use one of the official repositories, e.g.
[slm-dc-docker](https://github.com/eclipse-slm/slm-dc-docker), as a template and follow
[Playbook authors](/docs/development/playbook-migration).
