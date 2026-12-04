---
permalink: /docs/usage/resource-management/capabilities
---

# Capabilities

## Deployment Capabilities
Deployment Capabilities are used to deploy a service on a resource. They can be added dynamically via the REST API of the [Resource Management](/docs/usage/common/api#resource-management).

### Import officially supported Deployment Capabilities
After installation, a new Service Lifecycle Management instance has no deployment capabilities. At startup the `Resource Management` initializer imports the officially supported capabilities listed in `init/capabilities.json`. The file contains references to the capability repositories, each imported like an [import by repository URL and tag](#import-a-capability-from-its-repository):
```json
[
  { "repositoryUrl": "https://github.com/eclipse-slm/slm-dc-docker", "ref": "1.1.1" },
  { "repositoryUrl": "https://github.com/eclipse-slm/slm-cc-base", "ref": "1.1.0", "filePath": "capability.json" }
]
```
`filePath` is optional (default `capability.json`). Inline capability definitions (the full JSON of a capability, as in `POST /resources/capabilities`) are allowed in the same file, e.g. for development. A capability whose id already exists is updated, so a new release with new tags updates the capabilities. If an entry fails (repository or Resource Management not reachable, file missing, rejected definition), the other entries continue, the error is logged and the failed entries are retried every `slm.capabilities.init.retry-interval` (default `10m`) until all succeeded; capabilities that already exist stay as they are.

The default references are:
* [Docker](https://github.com/eclipse-slm/slm-dc-docker)
* [Portainer](https://github.com/eclipse-slm/slm-dc-docker-portainer)
* Base-Config ([slm-cc-base](https://github.com/eclipse-slm/slm-cc-base))
* [K3s-single](https://github.com/eclipse-slm/slm-dc-k3s-single)
* CODESYS ([slm-dc-codesys](https://github.com/eclipse-slm/slm-dc-codesys))
* Self Description Service ([ansible-role-resource-self-description-service](https://github.com/eclipse-slm/ansible-role-resource-self-description-service))

The cluster capabilities (Docker Swarm, K3s, K8s) are not part of the default import, see [Clusters](/docs/usage/resource-management/clusters).

#### Installations without internet access
The references point to `https://github.com/eclipse-slm/...`. Without access to GitHub, either
* mirror the repositories (with their tags) and rewrite the URLs with `slm.capabilities.init.repository-url-rewrites` of the initializer (environment variable `SLM_CAPABILITIES_INIT_REPOSITORYURLREWRITES`), a comma-separated list of `<prefix>=<replacement>`, e.g. `https://github.com/eclipse-slm/=https://git.internal/mirror/eclipse-slm/` (the longest matching prefix wins), or
* mount an own `capabilities.json` into the initializer (init directory `RESOURCEMANAGEMENT_INITDIRECTORIES`, default `/init/`).

Resource Management clones the repository for the import and the Ansible Service clones it again for every job (the rewritten URL is stored in the actions): both need access to the mirror over https. The execution environment images (`ghcr.io/eclipse-slm/ansible-ee-*`) are not rewritten; provide them in a registry reachable by the Docker host (see [Installation](/docs/getting-started/installation#ansible-service)).

### Import a capability from its repository
A capability whose repository contains a `capability.json` is imported by repository URL and tag: in the UI with **Add capability → Import** (repository URL, tag or branch; the file path is optional under *Advanced*), or with `POST /resources/capabilities/import-from-git` (`{"repositoryUrl": "...", "branch": "1.1.0", "filePath": "capability.json"}`, `branch` takes a branch or a tag) followed by `POST /resources/capabilities` with the returned definition. The import
* requires a fixed `id` in the definition: importing a new tag of the same capability updates it,
* sets `repo` and `ref` of every action without them to the repository URL and tag and replaces `${capability.version}` in `image` with the tag,
* checks the playbook contract (see below).

The format of `capability.json` is described in [Playbook authors](/docs/development/playbook-migration#capability-definition-capability-json).

### Compatibility (playbook contract)
A capability with Ansible actions declares the playbook contract its playbooks were written for (`"playbookContract": "1.0"`). Resource Management accepts it only if it is compatible with the contract of the SLM version (same major version, minor version not greater); otherwise adding, importing or initializing the capability fails with HTTP 422 and a message that names both versions, e.g. `Capability 'Docker' declares no playbookContract; this SLM supports playbook contract 1.x (up to 1.0)`. SLM 1.5.0 supports contract 1.0; capabilities of SLM ≤ 1.4 (AWX) have no contract and must be migrated, see [Playbook authors](/docs/development/playbook-migration#contract-version).

### Actions
The actions of a capability are executed by the [Ansible Service](/docs/getting-started/architecture#configuration-manager). Every action has the `actionClass` `AnsibleAction` and runs the playbook `playbook` from the git repository `repo` at `ref` (branch, tag or commit) inside the container image `image`:

| Property | Description |
|---|---|
| `actionType` | `INSTALL`, `UNINSTALL`, `DEPLOY`, `UNDEPLOY`, `UPDATE`, ... |
| `repo`, `ref` (in `capability.json`) | Omitted: set by the import to the repository URL and tag |
| `repo`, `ref`, `playbook` | Git repository, branch / tag / commit and playbook to run. Pin releases by tag. |
| `image` | Execution environment image. Must start with an allowed prefix (default `ghcr.io/eclipse-slm/`). Without `image` the bare base image is used, which contains no collections or roles. |
| `connectionTypes` | Connection types of the resource the action can run on (`ssh`, `WinSsh`, `winrm`, `http`, `tcp`). The names are case-insensitive. |
| `secretRefs` | List of Vault secrets (`name`, `engine`, `path`), available in the playbook as `slm_secrets.refs.<name>` |
| `repoCredentialRef` | Vault secret (`engine`, `path`) with the credentials for a private `repo` |
| `timeoutMinutes`, `resources` | Job timeout and container limits (cpus, memory) |
| `parameter` | Parameters requested from the user before the action runs |
| `skipable` | The action can be skipped (e.g. Docker is already installed) |
| `issueResourceCertificate` | Resource Management issues a certificate for the resource and passes it as `slm_secrets.params.resource_certificate` / `resource_private_key` |

How playbooks must be written: [Playbook authors](/docs/development/playbook-migration).

### Add a new Deployment Capability
Capabilities with a `capability.json` in their repository are best [imported from the repository](#import-a-capability-from-its-repository). A complete definition can also be added with the endpoint `POST /resources/capabilities` of the Resource Registry (with explicit `repo`, `ref` and `image` tag). A request at the example of the [Docker Deployment Capability](https://github.com/eclipse-slm/slm-dc-docker) looks like this:
::: warning ATTENTION
`<<your-slm-host>>` and [`<<your-keycloak-token>>`](/docs/usage/common/api#authentication) must be replaced! The tag of `image` is the tag of the capability (`ref`): the capability repository builds its execution environment for every tag.
:::
```sh
curl -X 'POST' \
  'http://<<your-slm-host>>:9010/resources/capabilities' \
  -H 'accept: application/json' \
  -H 'Realm: fabos' \
  -H 'Authorization: Bearer <<your-keycloak-token>>' \
  -H 'Content-Type: application/json' \
  -d '{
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
      "UNINSTALL": {
        "actionClass": "AnsibleAction",
        "actionType": "UNINSTALL",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.1.1",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:1.1.1",
        "playbook": "uninstall.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "DEPLOY": {
        "actionClass": "AnsibleAction",
        "actionType": "DEPLOY",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.1.1",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:1.1.1",
        "playbook": "deploy.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "UNDEPLOY": {
        "actionClass": "AnsibleAction",
        "actionType": "UNDEPLOY",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.1.1",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:1.1.1",
        "playbook": "undeploy.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "UPDATE": {
        "actionClass": "AnsibleAction",
        "actionType": "UPDATE",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.1.1",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:1.1.1",
        "playbook": "deploy.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      }
    },
    "supportedDeploymentTypes": [
      "DOCKER_CONTAINER",
      "DOCKER_COMPOSE"
    ],
    "clusterMemberTypes": []
  }'
```

If a Deployment Capability is located in a private git repository, the credentials are read from Vault. Store username and password (or token) in a Vault KV secret and reference it for each action:
```json
...
"actions": {
    ...
    "INSTALL": {
        "actionClass": "AnsibleAction",
        "actionType": "INSTALL",
        "repo": "https://my-private-git-repo/slm-dc-private",
        "ref": "main",
        "playbook": "install.yml",
        "repoCredentialRef": { "engine": "<<vault-engine>>", "path": "<<path-of-the-secret>>" }
      },
      ...
}
...
```

### Add a capability with its own execution environment
Jobs install nothing at start. Actions without `image` run in the default image (the bare base image `ghcr.io/eclipse-slm/ansible-ee-base:1.0.0`). If a playbook needs collections, roles or Python packages, the capability repository builds its own image as described in [Playbook authors](/docs/development/playbook-migration#add-a-capability-image) and the actions reference it as `image` (tag = capability tag).

### Use deployment capability to deploy service offerings
To allow a deployment capability to deploy a service offering with a particular deployment type, that deployment type must be defined in the `supportedDeploymentTypes` property of the deployment capability. Currently, service offerings can have the following deployment types:
* DOCKER_CONTAINER 
* DOCKER_COMPOSE
* KUBERNETES