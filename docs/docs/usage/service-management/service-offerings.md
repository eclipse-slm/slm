# Service Offerings
Services that are available for deployment via the Service Lifecycle Management are offered as so-called service offerings. A service offering can have multiple versions. After ordering a service offering, a new service instance is deployed based on the service offering and the selected version. 

Only **developers of a service vendor** and administrators can create and change offerings. A user becomes developer of a vendor when an administrator
adds them under **Admin → Service vendors** (see [First Steps – Step 3](/docs/getting-started/first-steps/step3-create-service-vendor)).

## Deployment types

Every version of an offering has exactly one deployment type. To be deployable, a device must have a
[deployment capability](/docs/usage/resource-management/capabilities) installed that supports this type.

| Deployment type | Definition | Supported by default capability |
|---|---|---|
| `DOCKER_CONTAINER` | Image repository and tag, restart policy, environment variables, labels, port mappings, volumes | Docker, Portainer |
| `DOCKER_COMPOSE` | Compose file plus optional `.env` and env files | Docker, Portainer |
| `KUBERNETES` | Kubernetes manifest file | K3s-single |
| `CODESYS` | CODESYS manifest file | CODESYS |
| `FILE_ARCHIVE` | An uploaded archive (`.tar.gz`, `.tgz` or `.zip`) that is delivered to the target; unpacking and activation are done by the capability | Capabilities that list `FILE_ARCHIVE` as supported deployment type |

### Docker Compose files

The compose file of a `DOCKER_COMPOSE` version is passed to the target as it is, including fields Service Management does
not know (`docker compose` on the target decides whether they are valid). Short and long syntax, anchors and merge keys
are supported. Service Management only changes the following parts:

| Part | Change |
|---|---|
| `environment`, `labels`, `ports`, `volumes` of a service | Values of [service options](#service-options): the value of the variable or label, the host port, the source of the volume. Everything else of the entry (host IP, `:ro`, ...) stays. |
| `env_file` | The variables of the env files are merged into `environment`; the files themselves are not copied to the target. |
| `${KEY}` | Replaced if `KEY` is defined in the `.env` file of the version. |
| `name` (project name) | Not passed on, the project name is the id of the service instance. |
| `container_name` | Not passed on, so that a service offering can be deployed more than once on a device. |
| `version` | Not passed on, it is obsolete. |

Other files next to the compose file are not copied to the target. Use inline `content` for `configs` instead of `file`,
and images from a registry instead of `build`.

A version whose compose file cannot be read (no valid YAML, no services, a wrong type of the parts above or a missing env
file) is rejected with HTTP 400; for Git-based offerings the version is skipped and the reason is logged.

:::caution
Fields that give a container more rights on the device (e.g. `privileged`, `cap_add`, `devices`, `pid: host`,
`network_mode: host` or mounts of host directories) are passed on as well. Check the compose file of an offering before
you deploy it.
:::

### File archives

For `FILE_ARCHIVE` (and `CODESYS`) the file is uploaded to the service offering version. The server validates the archive
(no absolute paths, no `..`, no links in tar archives, size limit `slm.service-management.file-archive.max-size`, default
200 MB) and calculates its SHA-256. The deployment playbook receives the variables `service_id`, `service_name`,
`service_version`, `artifact_sha256`, `artifact_filename`, `archive_type` (`tar.gz` or `zip`) and the secret `artifact_url`,
a short-lived pre-signed download URL. Offering-specific parameters go into the free maps `variables` (passed unchanged as
top-level playbook variables) and `secretVariables` (secret, `slm_secrets.params.<key>`) of the deployment definition; the
core does not interpret the keys, and string values may reference service option values as `${<option key>}`. The variables
of the core above take precedence. As soon as a service instance exists for a version, its file can no longer be
replaced (HTTP 409); create a new version instead.

Every version carries a read-only `contentHash`: a SHA-256 over everything that changes what is installed (deployment
definition including file hashes, service options, requirements, repositories, ports and version). It changes whenever
the content changes, e.g. to bind an approval to exactly this content.

Private container registries can be attached to a version as **service repositories** (type `DOCKER_REGISTRY`) so the
target can pull the images.

## Creating service offerings
There are two ways to create the service offering: Using a [wizard](#service-offering-wizard) or based on a [Git repository](#git-based-service-offerings).

### Service Offering Wizard
Go to **Manage offerings** in the menu (or click the button of the same name in the catalog). If you belong to several vendors, select the service vendor for which you want to create a new service offering. Then click **Add offering**.
![Button to add an offering](/img/figures/use/service-offerings/service-offering-create-1.png)

Click **Create step by step**.
![Choice between step by step and Git repository](/img/figures/use/service-offerings/service-offering-create-via-wizard-1.png)

Enter the details of the new service offering and click **Create**. A preview shows how it looks in the catalog.
![Form for a new offering](/img/figures/use/service-offerings/service-offering-create-via-wizard-2.png)

The service offering gets created and is shown in the list of offerings of the service vendor. To be able to deploy a service offering, a version must be created. To do this, click **Add version** (`+`) in the row of the new service offering, or open the row and click **Create first version**.
![New offering without a version](/img/figures/use/service-offerings/service-offering-create-via-wizard-3.png)

Enter the version number and select a deployment type. The following step in the wizard depends on the selected deployment type. In this case `Docker Container` is selected as deployment type.
![First step of the version wizard](/img/figures/use/service-offerings/service-offering-create-via-wizard-4.png)

Enter the details used to deploy a Docker container based on the service offering version. Mark an entry as **Service option** if it gets its value when the service is ordered.
![Deployment definition of a Docker container](/img/figures/use/service-offerings/service-offering-create-via-wizard-5.png)

Definitions such as port mappings, volumes, labels or environment variables can be shown to the user as service options when ordering. This allows the user to configure the service instance that will be deployed. In the step **Service options**, the options are generated from the marked entries and can be configured. Further details on the service options are described [here](#service-options). In the last step you can add [requirements](#service-requirements) and [dependencies](#dependencies-on-other-service-offerings). Finally, click **Create**.
![service-offering-create-via-wizard-6](/img/figures/use/service-offerings/service-offering-create-via-wizard-6.png)

The service offering version gets created and will be shown as a version of the newly created service offering.
![service-offering-create-via-wizard-7](/img/figures/use/service-offerings/service-offering-create-via-wizard-7.png)

### Git-based service offerings
To automatically create a service offering based on a Git repository, a file named `fabos.yaml` must be stored in the repository. This file contains all the necessary information to describe a service offering. The file is structured as shown in the example below. Files (e.g., images, compose files, environment variable files) are referenced via their file name and the relative path to the root of the Git repository. The file name `fabos.yml` is accepted as well. An example is available in a [public Git repository](https://github.com/eclipse-slm/slm-service-offering-example).

```yaml
name: My Service
serviceVendorId: 2eb5f19f-b75b-4bab-aa57-326320ff14ee
description: This is the long description of my service which will be shown in the 
             detail view of the service offering.
shortDescription: This is the short description of my service which will be shown in 
                  the overview of all service offerings.
coverImageFilename: my-service-cover.png
serviceCategoryName: Dashboard
version:
  serviceOptionCategories: []
  serviceRequirements: []
  serviceRepositories: []
  deploymentDefinition:
    deploymentType: DOCKER_COMPOSE
    composeFilename: docker-compose.yml
    envFilenames:
    - env.list
```

| Field | Description |
|---|---|
| `name`, `shortDescription`, `description` | Texts shown in the catalog. |
| `serviceVendorId` | ID of the vendor the offering belongs to. |
| `serviceCategoryName` | Name of an existing service category. |
| `coverImageFilename` | Optional cover image in the repository. |
| `version.deploymentDefinition` | Depends on `deploymentType`: `composeFilename` + `envFilenames` (`DOCKER_COMPOSE`); `imageRepository`, `imageTag`, `restartPolicy`, `environmentVariables`, `labels`, `portMappings`, `volumes` (`DOCKER_CONTAINER`); `manifestFilename` (`KUBERNETES`, `CODESYS`). |
| `version.serviceOptionCategories` | [Service options](#service-options) the user can fill in when ordering. |
| `version.serviceRequirements` | [Requirements](#service-requirements) the target device must fulfill. |
| `version.serviceRepositories` | IDs of container registries needed to pull images. |
| `version.dependencies` | Optional [dependencies on other service offerings](#dependencies-on-other-service-offerings). |
| `version.bomFilename` | Optional [bill of materials](#bill-of-materials) (CycloneDX JSON file next to `fabos.yaml`). |

Go to **Manage offerings** in the menu (or click the button of the same name in the catalog). If you belong to several vendors, select the service vendor for which you want to create a new service offering. Then click **Add offering**.
![Button to add an offering](/img/figures/use/service-offerings/service-offering-create-1.png)

Click **From a Git repository**.
![Choice between step by step and Git repository](/img/figures/use/service-offerings/service-offering-create-via-git-1.png)

Enter the URL of the Git repository and a pattern for the tags as regular expression (default `\d+.\d+.\d+`). All tags matching this regular expression will be created as a version of the service offering. The tag name is used as the version name. If the Git repository is private, switch on **Private repository** and enter user name and password. Finally, click **Create**.
![Form for an offering from a Git repository](/img/figures/use/service-offerings/service-offering-create-via-git-2.png)

The Service Lifecycle Management analyses the repository and checks whether version tags exist. A version of the service offering is created for each existing version tag. The Git repository will be checked periodically for new tags, and, if necessary, a new service offering version will be created. The interval at which the tags of the Git repository are checked (default: 15 minutes) can be configured with `SERVICE_MANAGEMENT.GIT_CHECK_INTERVAL_MINUTES`, see [Configuration](/docs/operations/configuration#service-management). The service offering then appears in the overview with all service offerings. For git-based service offerings, versions cannot be created or deleted manually. After a tag is deleted from the Git repository, the corresponding service offering version will also be deleted during the next check.
![service-offering-create-via-git-3](/img/figures/use/service-offerings/service-offering-create-via-git-3.png)

## Service Options
Service options allow the user to make configurations when ordering a service. The configured values are passed to the deployed service instance. A service option has the following properties:
* Relation: Relation to a section in the deployment definition (e.g., a service in a docker compose file).
* Key: Key to identify the service option.
* Name: Name of the service option.
* Description: Description of the service option.
* Option Type: Type of the service option. Possible types are: 
    * ENVIRONMENT_VARIABLE
    * PORT_MAPPING
    * VOLUME
    * LABEL
    * STRING_REPLACE (replaces a placeholder string in a Kubernetes manifest with the value)
* Default Value: The default value of the service option.
* Value Type: The value type is mainly used for how the input fields are queried from the user during an order of a service offering. Possible value types are:

| Value Type | Description                                                                                                                                                                                                                                                        |
|------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| STRING  | Input field for plain text                                                                                                                                                                                                                                         |
| PASSWORD | Input field for plain text. The text is masked.                                                                                                                                                                                                                    |
| BOOLEAN | Boolean value with checkbox as input.                                                                                                                                                                                                                              |
| NUMBER | Integer or decimal numbers.                                                                                                                                                                                                                                        |
| INTEGER | Integer numbers.                                                                                                                                                                                                                                                   |
| DECIMAL | Decimal numbers.                                                                                                                                                                                                                                                   |
| EMAIL | Input field with format check for email addresses.                                                                                                                                                                                                                 |
| IP | Input field with format check for IPv4 addresses.                                                                                                                                                                                                                  |
| ENUM | Dropdown with values from `Value Options` as elements.                                                                                                                                                                                                             |
| AUTO_GENERATED_UUID | A UUID is generated automatically.                                                                                                                                                                                                                                 |
| PORT | Port in the range from 0 to 65535                                                                                                                                                                                                                                  |
| VOLUME | Input field with format check for volumes.                                                                                                                                                                                                                         |
| AAS_SM_TEMPLATE | The semantic ID of a Asset Administration Shell (AAS) submodel can be defined. When the user orders the service offering, all AAS that have an instance of this submodel are searched in the AAS register. The result is presented to the user as a dropdown list. The selectable submodel templates are configured in the Resource Management (`slm.aas.submodel-templates`, name and semantic ID, empty by default). |
| SYSTEM_VARIABLE | Common system variables provided by the SLM (e.g., values from application properties)                                                                                                                                                                             |
| DEPLOYMENT_VARIABLE | Variables related to deployment: <br/>- TARGET_RESOURCE_ID: Id of the resource on which the service is deployed <br/>- TARGET_RESOURCE_IP: IP address of the resource on which the service is deployed <br/>- AAS_TOKEN_URL, AAS_CLIENT_ID, AAS_CLIENT_SECRET: read access to the BaSyx APIs (see below) <br/>- SLM_API_URL, SLM_TOKEN_URL, SLM_CLIENT_ID, SLM_CLIENT_SECRET: access to the Service Management API as the service instance itself, e.g. to report device audit events (see below) |
* Value Options: Possible options for values which the user can choose. Currently only relevant for Value Type `ENUM`.
* Required: If set to `true`, the user will be forced to make an input when ordering the service offering.
* Editable: If set to `true`, the user can change the default value when ordering the service offering. If set to `false`. The default value is visible (read-only) for the user.

#### Access to the AAS (BaSyx) APIs

The system variables `AAS_REGISTRY` and `SUBMODEL_REGISTRY` are the external URLs of the AAS and submodel registry.
From outside, the BaSyx APIs need a Keycloak access token with audience `basyx`; writing (any method but GET and HEAD)
also needs the realm role `basyx-write`. A service that reads AAS gets its own credentials with the deployment
variables `AAS_TOKEN_URL` (token endpoint of Keycloak), `AAS_CLIENT_ID` and `AAS_CLIENT_SECRET`: for an offering that
uses one of them, Service Management creates a Keycloak client `slm-service-<service instance id>` (client credentials
flow, audience `basyx`, without `basyx-write`, i.e. read access only) and deletes it with the service instance. The
service fetches a token with the client credentials grant and sends it as `Authorization: Bearer <token>`. The secret
is created with the client at the first deployment, stays the same across updates and rollbacks of the service
instance, and ends with the client when the service instance is undeployed; it is not stored in the order. Updates do
not rotate it, so a failed or held-back update job never locks out the running instance. Keycloak is called with the service
account of Service Management, so this also works for jobs started on behalf of someone or by Service Management
itself (e.g. the automatic rollback after a failed post-deployment check).

```yaml
        - relation: app
          key: AAS_CLIENT_SECRET
          name: AAS client secret
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: AAS_CLIENT_SECRET
          valueType: DEPLOYMENT_VARIABLE
          required: true
          editable: false
```

For `DOCKER_COMPOSE` offerings, an `ENVIRONMENT_VARIABLE` option only replaces a variable that the compose file already
declares. The option id is `<relation>|<key>`, where the relation is the name of the compose service, so the option
above sets `AAS_CLIENT_SECRET` of the service `app`, and only if `app` lists it under `environment:`. Otherwise the value
never reaches the container:

```yaml
services:
  app:
    image: ...
    environment:
      AAS_TOKEN_URL: ""
      AAS_CLIENT_ID: ""
      AAS_CLIENT_SECRET: ""
```

Alternatively the variable is declared in an env file referenced with `env_file:` (option with relation = env file
name, e.g. `env.list`) or in `.env` and referenced as `${AAS_CLIENT_SECRET}` in the compose file; in both cases it is
replaced only if the file already contains the key. `DOCKER_CONTAINER` offerings need no declaration: Service
Management adds every `ENVIRONMENT_VARIABLE` option to the container's environment itself.

#### Access to the Service Management API (device audit events)

A component that belongs to a service instance and runs on the device, e.g. a local guard that applies, rolls back or
blocks changes while the device is offline, reports what it did as audit events of its service instance
(`POST <SLM_API_URL>/services/instances/<service instance id>/audit-events`, store-and-forward). It gets its credentials
with the deployment variables

| Variable | Value |
|---|---|
| `SLM_API_URL` | External base URL of Service Management (`deployment.url` of Service Management, set by the installation as `DEPLOYMENT_URL`, e.g. `https://<host>/service-management`) |
| `SLM_TOKEN_URL` | Token endpoint of Keycloak (same value as `AAS_TOKEN_URL`) |
| `SLM_CLIENT_ID` | `slm-service-<service instance id>` |
| `SLM_CLIENT_SECRET` | Secret of that client |

These variables refer to the same Keycloak client `slm-service-<service instance id>` as the `AAS_*` variables; an
offering may use both, the secret is passed once per deploy or update job and is the same for the whole life of the
service instance. If the offering version uses
`SLM_CLIENT_SECRET`, Service Management additionally assigns the realm role `slm-device` to the client's service
account (the role is created in the realm if it does not exist) and adds an audience mapper for the client of Service
Management (`service_management`, the client id from its Keycloak configuration). With `AAS_CLIENT_SECRET` the client
gets the audience `basyx`. Missing access is added when a deploy or update job is prepared. Access that the new version
no longer uses is removed after the update succeeded, so the running instance keeps it if the job fails. An update to a
version that uses neither secret variable deletes the client.

The client is deleted with the service instance, and also if the deployment job is rejected or fails. In addition,
Service Management checks every hour for clients without service instance and deletes a client if two consecutive checks
find neither the instance nor a running operation of it
(`service-management.deployment.orphaned-client-check-interval-ms`).

Reporting audit events is bound to the service instance: the access token must carry the realm role `slm-device` and
its claim `azp` must be the instance's own client `slm-service-<service instance id>`; otherwise Service Management
answers 403. No membership in the owner group of the instance and no `groups` claim is needed, and no other identity
(not even an owner or admin) can report events for the instance. The instance's own client may also read its events
(`GET .../audit-events`); owners read them as before. Limits (configurable, `service-management.audit-events.*`): 50
events and 512 KiB per request (413: split the batch), 60 submitted events per minute and instance, rejected ones
included (429 with `Retry-After`), 4 KiB `details` per event (400) and 5000 stored events per instance (507). The role `slm-device` marks the client as a device: it cannot
start deploy, update or other jobs itself (change control).

With the same token, the device may read the autonomy policies that cover its own service instance
(`GET <SLM_API_URL>/autonomy-policies/effective?serviceInstanceId=<service instance id>`, versions and autonomy level of
such a policy), but nothing else of the autonomy policies API; it cannot change the autonomy level. See
[Autonomy Policies](/docs/usage/service-management/autonomy-policies#access-for-devices).

A device that changes something on its own may also read the [production window](/docs/usage/service-management/production-windows#devices)
of the resource its service instance runs on: `GET <SLM_API_URL>/services/instances/<service instance id>/production-window`.

```yaml
        - relation: guard
          key: SLM_CLIENT_SECRET
          name: SLM client secret
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: SLM_CLIENT_SECRET
          valueType: DEPLOYMENT_VARIABLE
          required: true
          editable: false
```

As for the `AAS_*` variables, a `DOCKER_COMPOSE` offering must declare the variables in the compose service named by
the relation (here `guard`), in an env file or in `.env`; `DOCKER_CONTAINER` offerings get them added automatically:

```yaml
services:
  guard:
    image: ...
    environment:
      SLM_API_URL: ""
      SLM_TOKEN_URL: ""
      SLM_CLIENT_ID: ""
      SLM_CLIENT_SECRET: ""
```

The component fetches a token with the client credentials grant (`grant_type=client_credentials`, `client_id`,
`client_secret` at `SLM_TOKEN_URL`) and sends it as `Authorization: Bearer <token>`.

#### How deployment variables reach the deployment job

The service option values of an order (including resolved variables) are part of the deployable compose file or
manifest, which is passed to the deployment job as a normal job variable and stored with the job request. An issued
client secret (`AAS_CLIENT_SECRET`, `SLM_CLIENT_SECRET`) is neither part of the stored order nor of the stored job
request: the compose file or manifest contains the placeholder `__slm_secret__service_client_secret__`, and the secret
itself is passed as secret job variable `slm_secrets.params.service_client_secret`, which is never stored and is masked
in the job log. The Ansible Service inserts it when it writes the variables of the job container, so the playbook of
the deployment capability receives the complete file. In a Kubernetes `Secret`, use `stringData` for the option (the
value is inserted as plain text, not base64-encoded).

For `FILE_ARCHIVE` offerings, an option with a client secret may only be referenced in `secretVariables` (secret job
variables); a reference in `variables` is rejected as an invalid service offering definition.

The service options of a service offering are organized into service option categories. A service option category consists of an id, a name and a list of service options.

Example for a service option categories definition:
```yaml
serviceOptionCategories:
    - id: 0
      name: Light
      serviceOptions:
        - relation: env.list
          key: COLOR
          name: "Color"
          description: 'The color to be displayed. Valid colors are: red, green, blue'
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: blue
          valueType: ENUM
          valueOptions:
            - red
            - green
            - blue
          required: true
          editable: true
        - relation: env.list
          key: BRIGHTNESS
          name: "Brightness"
          description: 'The brightness to be displayed \nValid brightness values are: [0 up to 100]'
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: 99
          valueType: INTEGER
          valueOptions: []
          required: true
          editable: true
        - relation: env.list
          key: EFFECT
          name: "Animation Effect"
          description: 'The animation effect to be displayed \nValid effects are: solid, blink, breath'
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: rainbow
          valueType: ENUM
          valueOptions:
            - solid
            - blink
            - breath
          required: true
          editable: true
    - id: 1
      name: Connection
      serviceOptions:
        - relation: env.list
          key: MSB_HOST
          name: The Host of the running MSB stack, preferably as IP
          description: The Host of the running MSB stack
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: 192.168.153.46
          valueType: STRING
          valueOptions: []
          required: true
          editable: true
        - relation: env.list
          key: MSB_UUID
          name: The UUID for the WS client of the MSB
          description: The UUID for the WS client of the MSB
          optionType: ENVIRONMENT_VARIABLE
          defaultValue: a5d2fbeb-bac5-4269-90ee-6813491734b5
          valueType: STRING
          valueOptions: []
          required: true
          editable: true
```

## Service requirements

Requirements restrict on which devices a version can be deployed. A requirement consists of one or more logic blocks
(`ANY` or `ALL`) over properties of the device's [digital twin](/docs/usage/resource-management/devices#digital-twin-asset-administration-shell).
A property is identified by its semantic ID (and optionally the semantic IDs of the parent submodels) and an expected
value.

```yaml
serviceRequirements:
  - key: gpu
    name: NVIDIA GPU
    logics:
      - type: ANY
        properties:
          - name: GPU vendor
            semanticId: https://example.org/semantics/gpu/vendor
            value: NVIDIA
```

When a user orders the version, SLM asks the Resource Management for all targets with a deployment capability that
supports the deployment type and filters single devices by their requirements. Only matching devices can be selected.

## Dependencies on other service offerings

A version can depend on service instances of other service offerings, e.g. an application that needs a database or
model server in a certain version. Each dependency names the service offering, a version range and a scope:

```yaml
version:
  dependencies:
    - serviceOfferingId: 6b1f8c2e-0f0e-4a3b-9a57-3c2d4f1e5a10
      versionRange: ">=1.2.0 <2.0.0"
      scope: SAME_RESOURCE
```

| Field | Description |
|---|---|
| `serviceOfferingId` | Service offering that has to run. |
| `versionRange` | Comparators `>=`, `>`, `<=`, `<`, `=` (or none for `=`) separated by spaces must all match, `\|\|` separates alternatives; empty or `*` matches every version. Versions are compared like semantic versions (`1.10.0` > `1.9.0`, `1.0.0-rc.1` < `1.0.0`, `1.2` = `1.2.0`). |
| `scope` | `SAME_RESOURCE`: an instance has to run on the device or cluster the new instance is deployed to. `ANY` (default): an instance has to run anywhere, among the service instances the user can access. |

Dependencies are checked when a version is saved (HTTP 400 otherwise): a version can not depend on its own service
offering, and dependencies must not form a cycle. For the cycle check the dependencies of a service offering are those
of its latest version (highest version, the newest one if equal): saving a version of A that depends on B is rejected
if the latest version of B depends on A, directly or through further offerings (A -> B -> A, A -> B -> C -> A). Older
versions of the other offerings are not considered. A Git import skips a version with invalid dependencies, the
initializer skips the offering (both logged).

A dependency on a service offering that does not exist (yet) is accepted with a warning in the log, through the API
as well as by imports: catalogs (initializer, Git repositories) are imported in no particular order, so the offering
may follow later. Offerings that do not exist take no part in the cycle check until they are imported. Whether the
dependency is fulfilled is checked when the version is ordered (no instance found: missing dependency).

Updating a version without the field `dependencies` keeps the stored dependencies, an empty list removes them. So
clients that do not know the field do not remove them.

When a version with dependencies is ordered, Service Management checks that for each dependency a service instance of
the service offering runs in a matching version. What happens if not is configured with
`service-management.offering-dependencies.enforcement` (environment variable
`SERVICE_MANAGEMENT_OFFERING_DEPENDENCIES_ENFORCEMENT`): `WARN` (default) logs a warning and deploys anyway, `ENFORCE`
rejects the order with HTTP 409 and the unfulfilled dependencies. The check can also be run without ordering:
`GET /services/offerings/{offeringId}/versions/{versionId}/dependency-check?resourceId=<resource id>`; the resource has
to be one the caller may read (404 otherwise).

For `SAME_RESOURCE` all service instances on the resource count, also those of other users (e.g. a shared model
server). The result only tells the versions of instances the user can access: if only instances of others in a
version out of range are there, the violation is a version mismatch without versions.

### Updates, rollbacks and rollouts

An update or rollback of a service instance to another version is checked the same way, with the same enforcement,
in both directions:

- **Dependencies of the target version:** as if the target version were ordered on the instance's resource. Example:
  updating an agent to a version that needs model server `>=3.0.0` on the same resource, where only `2.0.0` runs.
- **Dependents the change would break** (reason `BREAKS_DEPENDENT`): another service instance depends on the
  instance's offering, its dependency is fulfilled by the current version of the instance, not by the target version,
  and by no other instance of the offering in the scope of the dependency (on the same resource for `SAME_RESOURCE`,
  anywhere for `ANY`). Example: rolling a model server back to `1.0.0` while an agent on the same resource needs
  `>=2.0.0`. A dependent whose dependency is not fulfilled before the change does not block it. Dependents of other
  users count as well, but only instances the user can access are named: for the others the violation has no version
  id and no dependency details.

With `ENFORCE` the update or rollback is rejected with HTTP 409 and the violations, with `WARN` it is logged and runs.
The check runs wherever the update or rollback comes from: the REST API and UI, an approved change request, or a
[rollout](./service-rollouts.md). If the job has to wait for a [production window](./production-windows.md), the
check runs before the job is stored (a violating job never waits) and again when the window opens, against the
instances that run then; a violation at that point fails the waiting job with the reason. The same re-check applies
to waiting deployments. When the check runs again as the window opens, the SLM does not know the requester's access
rights at that moment, so the failure message names no service instances and no versions of other instances.

The automatic rollback after a failed post-deployment check is not checked, because it restores the version the
instance ran on before. A manual rollback is checked. So with `ENFORCE` a manual rollback can be refused (HTTP 409)
in a situation where the automatic one would have run, e.g. when an agent that needs the new model server version
was deployed after the update. To get out of this, an operator can:

- update or remove the dependent instance first (here the agent), so that the old version no longer breaks it, and
  then roll back; or
- temporarily set `service-management.offering-dependencies.enforcement` to `WARN`, roll back (the violation is
  logged), fix the dependent, and switch back to `ENFORCE`.

The check can be run without changing the instance:
`GET /services/instances/{instanceId}/versions/{versionId}/dependency-check`. The UI uses it to show the violations as
a warning in the confirmation dialogs of a version change and of a rollback.

### Undeploying

Undeploying an instance is checked like the reverse direction of a version change: the dependents that its instance
fulfils now and that no other instance in the scope of the dependency would fulfil afterwards are reported
(`BREAKS_DEPENDENT`). Example: removing a model server that an agent on the same resource needs. With `ENFORCE` the
undeployment is rejected with HTTP 409 and the violations, with `WARN` it is logged and runs. The check runs wherever
the undeployment comes from (REST API and UI, an approved change request) and again when a job that waited for a
[production window](./production-windows.md) starts. Dependents the user can not access are not named.

With change control, the check also runs when a change request for an update, rollback or undeployment is proposed: with
`ENFORCE` the change request is not created (HTTP 409 with the violations) instead of failing only when it is executed;
with `WARN` it is logged. The check runs again on execution.

The check can be run without undeploying: `GET /services/instances/{instanceId}/removal-dependency-check`. The UI uses
it to show the violations as a warning in the delete dialog.

In the UI the dependencies are edited in the last step (**Requirements**) of the version wizard and shown in the **Dependencies** tab of
the offering details.

### Versions in use and what a rollback restores

A version that service instances run on, or that an order of an existing instance installed, is **immutable**: changing
its content or deleting it is refused with HTTP 409 and the reason. Uploading the same content again is accepted (for
example a repeated import). If a Git-based offering changes the content of such a version in the repository, the SLM
logs it, keeps the stored version and goes on with the other versions of the offering.

The content that is locked and recorded as a hash on every order is the deployment definition, the service options,
requirements, repositories, ports, dependencies, the post-deployment check rule and the version name. So a running
observation window keeps the rule it started with. The bill of materials of such a version cannot be replaced or
removed either (adding one that is missing is possible), because it is part of the provenance of what was installed.

A rollback restores the **definition** of the earlier version, not necessarily the identical bits. These are not part
of the hash:

- image tags that can move (for example `latest` or a branch tag): pin images by digest if a rollback has to restore
  the same image;
- service repositories, which a version references by ID: changing a repository (URL, credentials) affects all
  versions that use it;
- the playbooks of the deployment capability: they are versioned with the capability, not with the offering.

The job of an automatic rollback or post-deployment check runs as the service account of the service management. The
user on whose behalf it runs (the user of the update) can read its log in the job list. A running update or rollback
is continued when the service management restarts: its result is recorded as soon as the job event arrives. The
outcome of the post-deployment verification is written to the [change log](./change-log.md) as `VERIFICATION`.

The service account is taken from the realm of the installation. An installation with several realms is not supported
for these automatic jobs yet.

## Who may change offerings

| Who | May |
|---|---|
| Every signed-in user | See offerings, versions and bills of materials, order services |
| Developers of a service vendor | Create, change and delete the offerings of this vendor and their versions, including requirements, files and bill of materials; manage the registries (service repositories) of this vendor |
| Administrators (`slm-admin`) | The same for every vendor, create, change and delete service categories |

Service Management checks this for every request, everything else is refused with HTTP 403. An offering can only be moved
to another vendor by someone who may change the offerings of both. A user who becomes developer of a vendor has to sign
in again before it takes effect.

With the API key of the service, offerings, versions, bills of materials, service repositories and service categories can
only be created or updated with `PUT`, which is what the initializer does.

### Secret values

The following values of a version are only returned to those who may change the offering (developers of the vendor,
administrators and the API key of the service). Everybody else gets `******` instead:

* the default value of a service option of type `PASSWORD`, and the environment variable of a `DOCKER_CONTAINER` offering
  this option belongs to,
* fixed values in `secretVariables` of a `FILE_ARCHIVE` offering. References such as `${DB_PASSWORD}` are not masked.

The same default values are masked in the orders and details of a service instance. In the text of compose files, env
files and manifests, the values listed above are masked as well, but SLM cannot recognise other passwords there: every
signed-in user can read them. The same applies to uploaded files and to options of another type than `PASSWORD`. Do not
write passwords there, define an option of type `PASSWORD` instead, best without a default value.

A masked value in a request means "unchanged":

* When a version is saved, the stored value is kept. If there is none (e.g. in a new version), the request is refused
  with HTTP 400.
* In an order, it stands for the default value of the option; in an update of a service instance, for its current value.

The comparison of two versions in a [change request](change-requests.md) never shows these values, not even to
developers of the vendor. A value that differs between the versions is shown as `****** (changed)`.

An offering from a Git repository belongs to the vendor the repository was added for. A different `serviceVendorId` in
`fabos.yaml` is ignored (with a warning in the log). If the `id` in the file is the one of an existing offering of another
vendor, the import is refused.

## Bill of materials

A version can carry a bill of materials (BOM) as [CycloneDX](https://cyclonedx.org/) JSON document: the software
components, libraries, container images and, for AI services, machine learning models with their model cards
(CycloneDX 1.5+ ML-BOM). Service Management accepts any CycloneDX JSON document with `bomFormat: CycloneDX` and a
`specVersion` (no schema validation) and stores it with the version (in a table of its own, so it is only read
when the BOM itself is requested). Documents larger than `service-management.bill-of-materials.max-size` (default
`5MB`, environment variable `SERVICE_MANAGEMENT_BILL_OF_MATERIALS_MAX_SIZE`) are rejected with HTTP 413.

A BOM is a supply-chain statement about the version, so only those who may change the version can set or remove it (see
[Who may change offerings](#who-may-change-offerings)). In the UI open **Manage offerings**, edit the version and use the
card **Bill of materials**; for a new version choose the file while creating it. Everybody can read it in the catalog.

| Method | Path | Description |
|---|---|---|
| `PUT` | `/services/offerings/{offeringId}/versions/{versionId}/bill-of-materials` | Set or replace the BOM (body: the JSON document, `application/json` or `application/vnd.cyclonedx+json`) |
| `GET` | same | Download the BOM (404 if the version has none) |
| `DELETE` | same | Remove the BOM |

A Git-based or imported offering references the BOM file with `version.bomFilename`. The version API shows with
`hasBillOfMaterials` whether a version has one. In the UI the **Bill of materials** tab of the offering details lists
the components (for machine learning models also task, architecture family, quantization and datasets of the model
card) and downloads the BOM.

The digital twin of a version with a BOM gets the submodel `BillOfMaterials` (id `BillOfMaterials-<version id>`,
semantic ID `https://eclipse.dev/slm/aas/sm/BillOfMaterials`): a `File` element `BillOfMaterialsFile` with the
download URL of the full document, the format data (`SpecVersion`, `SerialNumber`, ...) and the list `Components` with
name, version, type, purl, SHA-256 hash and licenses of each component, and a `ModelCard` collection for machine
learning models. `Components` lists at most `service-management.bill-of-materials.aas.max-components` (default 2000)
components; `ComponentCount` is the number of all components and `ComponentsTruncated` tells whether the list lacks
some of them.

## Ordering and service instances

::: info GO TO
Catalog
:::

Click **Deploy** on an offering. The page has three parts:

1. **Where:** the devices and clusters that meet the requirements of the version. You can select one or several, at most
   200. Search and location help to find them.
2. **Settings:** the service options of the version.
3. **Check:** a summary. Click **Deploy** to start.

SLM creates a **service instance** and triggers the `DEPLOY` action of the deployment capability as a job. For several
targets the services are started one after the other with the same settings; keep the page open until all are started. The
page then shows for each target whether its deployment was started. How it ends is shown under **Jobs**.

::: info GO TO
Services
:::

lists all service instances of the user. Search for a service, device or tag, filter by version, or click **Updates** to see
only instances with a newer version. Click a row for a preview, or the name to open the page of the instance. The arrows
in the preview lead to the previous and the next instance of the list; `Esc` or a second click on the row closes it. On a
narrow screen a click opens the page right away.

The page of an instance has the tabs overview, options, access, versions, change log and orders. Each instance has its own
address (`/services/instances/<id>`), so you can link to it. The actions menu (three dots) in the list and on the page
changes the version or deletes the instance. Deleting an instance triggers the `UNDEPLOY` action and removes the service
from the device. Instances can be organized in **service instance groups**; **By group** arranges the list by them.

A complete walkthrough is part of the [First Steps](/docs/getting-started/first-steps/step5-deploy-service).
