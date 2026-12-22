# Clusters

::: warning Requires a cluster capability
None of the [default capabilities](./capabilities#default-capabilities) defines cluster member types. The cluster
features described here require a cluster capability such as [slm-dc-k8s](https://github.com/eclipse-slm/slm-dc-k8s) to be added first, see
[Add a capability via API](./capabilities#add-a-capability-via-api).
:::

The Service Lifecycle Management enables the [installation of new clusters](#install-new-clusters) and the integration of [existing clusters (managed clusters)](#add-managed-clusters). To deploy a service offering into a cluster, the corresponding deployment capability must have the deployment type of the service offering defined in the property `supportedDeploymentTypes`(see section [Deployment Capabilites](/docs/usage/resource-management/capabilities#deployment-capabilities) for details).

::: tip Status of the official cluster playbooks
The playbooks of the cluster capabilities (`slm-dc-k3s`, `slm-dc-docker-swarm`, `slm-dc-k8s`) are migrated to the contract of the [Ansible Service](/docs/development/playbook-migration#migration-status-of-the-official-playbooks) and run in the images `ansible-ee-k3s`, `ansible-ee-docker-swarm` and `ansible-ee-k8s`. They are not part of the default import (`init/capabilities.json`), see [How clusters are executed](#how-clusters-are-executed). Examples below show the structure of a capability definition.
:::

## Install new clusters
A corresponding cluster deployment capability must be available to allow the installation of a new cluster. That deployment capability must have an `INSTALL` action and a definition for `clusterMemberTypes`.
<br><br>
Example from the [official K8S deployment capability](https://github.com/eclipse-slm/slm-dc-k8s):
```json
{
    ...
    "actions": {
        ...
        "INSTALL": {
        "actionClass": "AnsibleAction",
        "actionType": "INSTALL",
        "repo": "https://github.com/eclipse-slm/slm-dc-k8s",
        "ref": "1.2.1",
        "image": "ghcr.io/eclipse-slm/ansible-ee-k8s:1.1.0",
        "playbook": "install.yml",
        ...
    },
    ...
    "clusterMemberTypes": [
        {
            "name": "k8s_master",
            "prettyName": "Control-Plane Master",
            "minNumber": 3,
            "scalable": false
        },
        {
            "name": "k8s_node",
            "prettyName": "Worker",
            "minNumber": 1,
            "scalable": true
        },
        {
            "name": "haproxy",
            "prettyName": "External Proxy",
            "minNumber": 1,
            "scalable": false
        }
    ],
    ...
}
```

### Install new Kubernetes clusters
The Service Lifecycle Management provides an [official K8S deployment capability](https://github.com/eclipse-slm/slm-dc-k8s), which supports the installation of new clusters. At least 5 hosts are required to set up a new Kubernetes cluster.

Example:
* Go to **Clusters** and click **Add cluster**.
  ![Button to add a cluster](/img/figures/use/cluster-create-new-1.png)

* Configure the cluster:
  * Select **New cluster**.
  * Select `Kubernetes` as **Cluster type**.
  * Select the devices for each role. The form shows how many each role needs at least. A device can have only one role,
    and devices that already belong to a cluster cannot be selected.
  * Click **Create cluster**. The automation to set up your Kubernetes cluster starts. It takes a few minutes.

  ![Form for a new cluster](/img/figures/use/cluster-create-new-4.png)

* After the automation has finished, your new Kubernetes cluster is shown under **Clusters**.
  ![List with the new cluster](/img/figures/use/cluster-create-new-5.png)

### Change or delete a cluster
The actions menu (three dots) of a cluster offers **Add node**, **Remove node** and **Delete cluster**.

Deleting a cluster uninstalls it from its devices. A cluster on which services still run cannot be deleted; the dialog
lists these services. For a failed cluster you can select **Remove without uninstalling**, for example if its devices
cannot be reached. The cluster is then removed from SLM right away, and what it installed on its devices stays there.

## Add managed clusters
Already existing clusters can be added as managed clusters. To allow the addition of a managed cluster, a corresponding cluster deployment capability must be available. That deployment capability must have an `INSTALL` action with the property `skipable: true`. Configuration parameters in the action, can be used to query information required for accessing the cluster.
<br><br>
Example from the [official K8S deployment capability](https://github.com/eclipse-slm/slm-dc-k8s):
```json
{
    ...
    "actions": {
        ...
        "INSTALL": {
            "actionClass": "AnsibleAction",
            "actionType": "INSTALL",
            "repo": "https://github.com/eclipse-slm/slm-dc-k8s",
            "ref": "1.2.1",
            "image": "ghcr.io/eclipse-slm/ansible-ee-k8s:1.1.0",
            "playbook": "install.yml",
            "skipable": true,
            "configParameters": [
                {
                "name": "kubeconfig",
                "prettyName": "Kube Config",
                "description": "...",
                "secret": true,
                "valueType": "FILE",
                "requiredType": "SKIP"
                },
                {
                "name": "namespace",
                "prettyName": "Namespace",
                "description": "...",
                "secret": true,
                "valueType": "STRING",
                "requiredType": "SKIP"
                }
            ]
        },
        ...
    },
    ...
}
```

### Kubernetes Clusters
The Service Lifecycle Management provides an [official K8S deployment capability](https://github.com/eclipse-slm/slm-dc-k8s), which supports managed clusters. It requires a [kubeconfig file](https://kubernetes.io/docs/concepts/configuration/organize-cluster-access-kubeconfig/) and a namespace in the cluster. The Service Lifecycle Management will deploy all services into this namespace.

Example:
* Go to **Clusters** and click **Add cluster**.
  ![Button to add a cluster](/img/figures/use/cluster-add-existing-1.png)

* Add the details of the cluster:
  * Select **Existing cluster**.
  * Select `Kubernetes` as **Cluster type**.
  * Select the kubeconfig file of the Kubernetes cluster you want to add, or paste its content into **Content of the file**.
  * Enter the name of the namespace where the Service Lifecycle Management should deploy your services.
  * Click **Add cluster**. SLM connects the cluster and installs nothing on it.

  ![Form for an existing cluster](/img/figures/use/cluster-add-existing-4.png)

* Your Kubernetes cluster is shown under **Clusters**.
  ![List with the added cluster](/img/figures/use/cluster-add-existing-5.png)


## How clusters are executed
Cluster actions (create, scale, delete) run as jobs of the [Ansible Service](/docs/operations/ansible-service) with several target hosts:
* The inventory contains the members of the cluster. Each host is in the groups of its connection type (`ssh`, ...) and of its member type (`k8s_master`, `k3s_agent`, ...).
* All members are equal targets of the job; the job is linked to every member resource. In scale up / scale down jobs the resource that is added or removed is additionally in the group `scale_target`, the existing members are only in their member type groups. `slm.resource_ids` lists all member resources.
* A cluster can only be scaled in status `READY`; a scale request for a cluster in any other status (for example `INSTALL` after a failed or timed out install) is rejected with 409.
* Deleting a cluster while it is being created or scaled first cancels that job and waits until it has ended (up to `resource-management.clusters.cancel-wait-seconds`, default 60). Then the cluster is uninstalled; after a canceled scale up, the resource that was being added is uninstalled too. Only the user who started the running job, or an admin, can cancel it. For anyone else, and if the job has not ended in time, the delete is rejected with 409 (the job is canceled anyway, so a later delete works).
* A resource cannot be deleted while it is a member of a cluster (409): scale it out of the cluster or delete the cluster first.
* Cluster notifications (created, scaled, deleted, failed) carry `clusterId`, `clusterName` and `clusterType` as payload. When a delete cancels a running job, that job's end is not reported as a failure.
* A FAILED cluster whose uninstall cannot run, e.g. because its members are unreachable, can be removed with *Remove without uninstalling* in the delete dialog (`DELETE /resources/clusters/{id}?force=true`): SLM removes the cluster and its secrets without the uninstall job. What the cluster installed on reachable members stays there.
* If the job of a create or delete fails, is canceled or times out (or no result arrives within its timeout), the cluster gets the status `FAILED` and the user is notified; a `FAILED` cluster can only be deleted (deleting it removes what the install left behind). A failed scale keeps the cluster as it was. Clusters still in `INSTALL` or `UNINSTALL` when the Resource Management restarts are set to `FAILED`, as the results of their jobs are lost.
* The playbook returns the kubeconfig of a new Kubernetes cluster as secret output `kube_conf` via `slm_secret_outputs`. The Ansible Service writes it to Vault `resources/<groupId>/clusters/<clusterId>`; it never appears in the job data, events or logs. For Kubernetes deployments on a cluster the kubeconfig is passed as secret reference `kubernetes_cluster` (the same Vault path, key `kubeconfig` or `kube_conf`, optionally `namespace`), which the playbook reads as `slm_secrets.refs.kubernetes_cluster`.
* Remember that `hosts: all` contains `localhost`, see [Playbook authors](/docs/development/playbook-migration#hosts-all-includes-localhost).

## Access to the kubeconfig of a cluster
The owner group of a cluster (by default the personal group `/users/<userId>` of the user who creates it) can read and write the secrets of the cluster in Vault `resources/<groupId>/clusters/<clusterId>`, see [Secrets of a group](/docs/usage/common/user-management#secrets-of-a-group). That is how the install job stores the kubeconfig with the token of the user, and how members of the owner group use it later (for example to deploy services to the cluster). The owner group needs a Vault group: personal groups get one when the user is created through SLM; creating a cluster for a group without one is rejected (422).
