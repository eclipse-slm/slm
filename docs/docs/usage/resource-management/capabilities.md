---
permalink: /docs/usage/resource-management/capabilities
---

# Capabilities

## Deployment Capabilities
Deployment Capabilities are used to deploy a service on a resource. They can be added dynamically via the REST API of the [Resource Management](/docs/usage/common/api#resource-management).

### Import officially supported Deployment Capabilities
After installation, a new Service Lifecycle Management instance has no deployment capabilities. During the first startup the `Resource Management` initializer imports the officially supported capabilities from `init/capabilities.json`:
* [Docker](https://github.com/eclipse-slm/slm-dc-docker)
* [Portainer](https://github.com/eclipse-slm/slm-dc-docker-portainer)
* Base-Config ([slm-cc-base](https://github.com/eclipse-slm/slm-cc-base))
* [K3s-single](https://github.com/eclipse-slm/slm-dc-k3s-single)
* CODESYS ([slm-dc-codesys](https://github.com/eclipse-slm/slm-dc-codesys))
* Self Description Service ([ansible-role-resource-self-description-service](https://github.com/eclipse-slm/ansible-role-resource-self-description-service))

The cluster capabilities (Docker Swarm, K3s, K8s) are not part of the default import, see [Clusters](/docs/usage/resource-management/clusters).

### Actions
The actions of a capability are executed by the [Ansible Service](/docs/getting-started/architecture#configuration-manager). Every action has the `actionClass` `AnsibleAction` and runs the playbook `playbook` from the git repository `repo` at `ref` (branch, tag or commit) inside the container image `image`:

| Property | Description |
|---|---|
| `actionType` | `INSTALL`, `UNINSTALL`, `DEPLOY`, `UNDEPLOY`, `UPDATE`, ... |
| `repo`, `ref`, `playbook` | Git repository, branch / tag / commit and playbook to run. Pin releases by tag. |
| `image` | Execution environment image. Must start with an allowed prefix (default `ghcr.io/eclipse-slm/`). Without `image` the bare base image is used, which contains no collections or roles. |
| `connectionTypes` | Connection types of the resource the action can run on (`ssh`, `WinSsh`, `winrm`, `http`, `tcp`). The names are case-insensitive. |
| `secretRefs` | List of Vault secrets (`name`, `engine`, `path`), available in the playbook as `slm_secrets.refs.<name>` |
| `repoCredentialRef` | Vault secret (`engine`, `path`) with the credentials for a private `repo` |
| `timeoutMinutes`, `resources` | Job timeout and container limits (cpus, memory) |
| `parameter` | Parameters requested from the user before the action runs |
| `skipable` | The action can be skipped (e.g. Docker is already installed) |
| `issueResourceCertificate` | Resource Management issues a certificate for the resource and passes it as `slm_secrets.params.resource_certificate` / `resource_private_key` |

The legacy action class `AwxCapabilityAction` / `AwxAction` (`awxRepo`, `awxBranch`) does not exist anymore. How playbooks must be written: [Playbook authors](/docs/development/playbook-migration).

### Add a new Deployment Capability
Additional deployment capabilites can be imported using the endpoint `POST /resources/capabilites` of the Resource Registry. A request at the example of the [Docker Deployment Capability](https://github.com/eclipse-slm/slm-dc-docker) looks like this:
::: warning ATTENTION
`<<your-slm-host>>` and [`<<your-keycloak-token>>`](/docs/usage/common/api#authentication) must be replaced! Replace `<<slm-version>>` with the SLM release (e.g. `1.5.0-RELEASE`): the placeholder `${slm.version}` used in the `init` files is resolved by the initializer only.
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
    "type": ["SETUP", "DEPLOY"],
    "actions": {
      "INSTALL": {
        "actionClass": "AnsibleAction",
        "actionType": "INSTALL",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.0.6",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:<<slm-version>>",
        "playbook": "install.yml",
        "connectionTypes": ["ssh", "WinSsh"],
        "skipable": true
      },
      "UNINSTALL": {
        "actionClass": "AnsibleAction",
        "actionType": "UNINSTALL",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.0.6",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:<<slm-version>>",
        "playbook": "uninstall.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "DEPLOY": {
        "actionClass": "AnsibleAction",
        "actionType": "DEPLOY",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.0.6",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:<<slm-version>>",
        "playbook": "deploy.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "UNDEPLOY": {
        "actionClass": "AnsibleAction",
        "actionType": "UNDEPLOY",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.0.6",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:<<slm-version>>",
        "playbook": "undeploy.yml",
        "connectionTypes": ["ssh", "WinSsh"]
      },
      "UPDATE": {
        "actionClass": "AnsibleAction",
        "actionType": "UPDATE",
        "repo": "https://github.com/eclipse-slm/slm-dc-docker",
        "ref": "1.0.6",
        "image": "ghcr.io/eclipse-slm/ansible-ee-docker:<<slm-version>>",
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
        "image": "ghcr.io/eclipse-slm/ansible-ee-base:<<slm-version>>",
        "playbook": "install.yml",
        "repoCredentialRef": { "engine": "<<vault-engine>>", "path": "<<path-of-the-secret>>" }
      },
      ...
}
...
```

### Add a capability with its own execution environment
Jobs install nothing at start. If a playbook needs collections, roles or Python packages that are not contained in the image of an existing capability, create an image for it as described in [Playbook authors](/docs/development/playbook-migration#add-a-capability-image) and set it as `image` of the actions.

### Use deployment capability to deploy service offerings
To allow a deployment capability to deploy a service offering with a particular deployment type, that deployment type must be defined in the `supportedDeploymentTypes` property of the deployment capability. Currently, service offerings can have the following deployment types:
* DOCKER_CONTAINER 
* DOCKER_COMPOSE
* KUBERNETES