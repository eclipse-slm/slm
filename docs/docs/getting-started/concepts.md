# Concepts

This page explains the core terms of the Service Lifecycle Management and how they relate to each other. Knowing them
makes the rest of the documentation much easier to follow.

```text
 Service Vendor ──offers──▶ Service Offering ──has──▶ Version ──defines──▶ Deployment type + Requirements + Options
                                                         │
                                                 order   │  match requirements ⇄ AAS of device
                                                         ▼
 Device (Resource) ──has installed──▶ Capability ──deploys──▶ Service Instance
        │                                  │
        └── Remote access + Credential     └── Actions = Ansible playbooks executed as Jobs
```

## Resource side

**Device (resource)**
: A computer managed by SLM: edge device, industrial PC, server or VM. It is identified by hostname and IP address and
  reachable via a *remote access* (SSH, WinRM, …). See [Devices](/docs/usage/resource-management/devices).

**Cluster**
: A group of devices that together form a deployment target, e.g. a Kubernetes cluster. See
  [Clusters](/docs/usage/resource-management/clusters).

**Capability**
: A feature that can be installed on a device, defined as a set of *actions* (install, uninstall, deploy, …) that are
  implemented as Ansible playbooks. A **deployment capability** (e.g. Docker, K3s) turns a device into a target for
  service deployments; a **base configuration capability** only configures the device. See
  [Capabilities](/docs/usage/resource-management/capabilities).

**Profiler**
: A playbook that collects information about a device and stores it in the device's digital twin. See
  [Profiler](/docs/usage/resource-management/profiler).

**Driver**
: An external component that talks to devices using vendor specific protocols, used for
  [discovery](/docs/usage/resource-management/discovery) and [firmware updates](/docs/usage/resource-management/firmware-update).

## Service side

**Service vendor**
: An organization or team that provides services. Users can be assigned as *developers* of a vendor and may then
  create and edit its offerings.

**Service category**
: A simple label to group offerings in the catalog (e.g. *Dashboard*, *Database*).

**Service offering**
: An entry in the service catalog, e.g. *Node-RED*. Offerings are created with a wizard or synchronized from a Git
  repository. See [Service Offerings](/docs/usage/service-management/service-offerings).

**Service offering version**
: A concrete, deployable version of an offering. It contains the **deployment definition** (deployment type
  `DOCKER_CONTAINER`, `DOCKER_COMPOSE`, `KUBERNETES` or `CODESYS` plus the files), **service options** that users fill in
  when ordering, and **service requirements**.

**Service requirement**
: A condition on the digital twin of a device (e.g. a submodel property). Only devices that fulfill all requirements are
  offered as deployment targets.

**Order / service instance**
: Ordering a version on a target creates a **service instance** – the running deployment. Instances can be grouped and
  are removed (undeployed) at the end of their lifecycle.

## Cross-cutting

**Job**
: Every action that changes a device (install capability, deploy service, run profiler) is executed asynchronously as a
  job by the [Ansible Service](/docs/operations/ansible-service): the playbook runs in its own container. Jobs, their
  state and log are listed in the **Jobs** section of the UI.

**Asset Administration Shell (AAS)**
: The standardized digital twin of the [Industrial Digital Twin Association](https://industrialdigitaltwin.org/). SLM
  creates an AAS for every device and every service offering version and stores it in an
  [Eclipse BaSyx](https://eclipse.dev/basyx/) infrastructure. Submodels describe properties such as nameplate,
  hardware or software.

**Credential**
: Secret data (username/password, key pair) stored in Vault and linked to the entities that use it. See
  [Credential Management](/docs/usage/common/credential-management).

**User, group, role**
: Users are managed in Keycloak (realm `fabos`). The realm role `slm-user` grants access to SLM, `slm-admin` grants
  access to the **Admin** section. Every user owns a personal group `/users/<user-id>` that owns the user's devices and
  credentials. See [User Management](/docs/usage/common/user-management).

## The service lifecycle

| Phase | What happens in SLM |
|---|---|
| **Release** | A vendor publishes a new offering version (wizard or Git tag). |
| **Deploy** | A user orders the version. SLM finds matching devices, runs the `DEPLOY` action of the deployment capability and creates a service instance. |
| **Operate** | The instance, its device and jobs are monitored. New versions can be rolled out with the `UPDATE` action. |
| **Decommission** | The instance is deleted; SLM runs the `UNDEPLOY` action and frees the device. |
