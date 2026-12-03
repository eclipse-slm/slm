---
permalink: /docs/getting-started/installation/
next: /docs/getting-started/first-steps/
---

# Installation

## Prerequisites
* Docker

## Install
The installation of the Eclipse Service Lifecycle Management can be done via an installer component. The installer can be started directly on the host where the SLM 
should be installed. Alternatively, it can also be started on a different host and install the SLM remotely via SSH. The installers offers an Web-UI to follow the 
installation process and see the logs. Non-interactive installation is also possible via a CLI mode without UI.

::::tabs
== Script
Run the following commands to start the SLM installer. It will start a UI where you can follow start the installation process and see the logs. After the 
installation is finished, you can stop the installer with the button in the top-right app bar.

::: warning ATTENTION
**The script will request the hostname where the SLM will be installed. Use lowercase for the hostname to avoid case problems (e.g. with token authentication)**
:::

```shell
curl -fsSL -o slm-installer.sh https://raw.githubusercontent.com/eclipse-slm/slm/develop/stack/installer/slm-installer.sh
chmod +x slm-installer.sh
./slm-installer.sh --mode ui
```

Alternative the installer can also be started in CLI mode without UI. In this case the installer will run the installation routine and exit after it has finished:
```shell
curl -fsSL -o slm-installer.sh https://raw.githubusercontent.com/eclipse-slm/slm/develop/stack/installer/slm-installer.sh
chmod +x slm-installer.sh
./slm-installer.sh --mode install
```
==
== Docker
::: warning For Ubuntu 24+ users
**Disable Apparmor for rsyslogd as follows:**
```sh
sudo ln -s /etc/apparmor.d/usr.sbin.rsyslogd /etc/apparmor.d/disable/
sudo apparmor_parser -R /etc/apparmor.d/usr.sbin.rsyslogd
```
:::

Set in your current shell the environment variables `SLM_HOSTNAME`, `SLM_IP`, `SLM_VERSION` and `INSTALL_DIRECTORY` for the host where the SLM will be installed. E.g.:
```sh
export SLM_HOSTNAME=myhost.local
export SLM_IP=172.17.0.1
export SLM_VERSION=1.5.0-SNAPSHOT
export INSTALL_DIRECTORY=/opt/eclipse-slm
```
::: warning ATTENTION
**Use lowercase for the hostname to avoid case problems (e.g. with token authentication)**
:::

| Environment Variable | Description |
|----------------------|-------------|
| SLM_HOSTNAME         | Hostname under which the SLM is reachable, passed to the installer with `--env` |
| SLM_IP               | IP address of the host, passed to the installer with `--env` |
| SLM_VERSION          | Version of the SLM, selects the tag of the installer image (the installer installs the version of its image tag) |
| INSTALL_DIRECTORY    | Absolute path on the host for the configuration and deployment files of the SLM, passed to the installer with `--env` |

By default, the installer sets up the SLM on the host on which it is running. To install the SLM on a remote host, the
following environment variables must be set and added via the `--env` flag to the `docker run` command below:

| Environment Variable     | Description                       |
|--------------------------|-----------------------------------|
| DEPLOYMENT_HOST_HOSTNAME | Hostname or ip of the remote host |
| DEPLOYMENT_HOST_USER     | SSH username of remote host       |
| DEPLOYMENT_HOST_PASSWORD | SSH password of remote host       |

Run the following command to start the SLM installer:

```sh
docker run \
  --rm \
  --name eclipse-slm-installer \
  --pull=always \
  --env SLM_HOSTNAME=$SLM_HOSTNAME \
  --env SLM_IP=$SLM_IP \
  --env INSTALL_DIRECTORY=$INSTALL_DIRECTORY \
  --volume /var/run/docker.sock:/var/run/docker.sock \
  --volume $INSTALL_DIRECTORY:/install \
  --volume $INSTALL_DIRECTORY:$INSTALL_DIRECTORY \
  --add-host $SLM_HOSTNAME:host-gateway \
  ghcr.io/eclipse-slm/slm/installer-api:$SLM_VERSION \
  install
```

* `--volume $INSTALL_DIRECTORY:$INSTALL_DIRECTORY`: the install directory must be mounted under **the same path** as on the
  host. The installer writes the configuration files to `INSTALL_DIRECTORY` and starts the SLM containers via the Docker
  socket of the host, so the bind mounts of these containers refer to paths on the host.
* `--add-host $SLM_HOSTNAME:host-gateway` (optional): the installer calls the services of the SLM via `SLM_HOSTNAME`. The
  option is only needed if `SLM_HOSTNAME` cannot be resolved via DNS from inside a container (e.g. a name that is only
  defined in `/etc/hosts` of the host, like `myhost.local`).
==
::::

### HTTPS
SLM initializes its own PKI in Vault, including a dedicated Root CA, and issues certificates used by Traefik. Traefik acts as the HTTPS reverse proxy 
and terminates TLS for incoming traffic. If you want to use your own certificate chain, place an additional proxy in front of Traefik. For more details, 
see [Architecture - HTTPS](./architecture#https).

## Uninstall
::::tabs
== Script
Run the following commands to start the uninstallation of the SLM:
```sh
curl -fsSL -o slm-installer.sh https://raw.githubusercontent.com/eclipse-slm/slm/develop/stack/installer/slm-installer.sh
chmod +x slm-installer.sh
./slm-installer.sh --mode uninstall
```
==
== Docker
Set in your current shell the environment variables `SLM_VERSION` (tag of the installer image) and `INSTALL_DIRECTORY`
(the install directory used for the installation), e.g.:
```sh
export SLM_VERSION=1.5.0-SNAPSHOT
export INSTALL_DIRECTORY=/opt/eclipse-slm
```

Run the following docker command to start the uninstallation of the SLM:
```sh
docker run \
  --rm \
  --name eclipse-slm-uninstaller \
  --pull=always \
  --env INSTALL_DIRECTORY=$INSTALL_DIRECTORY \
  --volume /var/run/docker.sock:/var/run/docker.sock \
  --volume $INSTALL_DIRECTORY:/install \
  --volume $INSTALL_DIRECTORY:$INSTALL_DIRECTORY \
  ghcr.io/eclipse-slm/slm/installer-api:$SLM_VERSION \
  uninstall
```
`SLM_HOSTNAME` and `SLM_IP` are not needed for the uninstallation. As for the installation, the install directory must be
mounted under the same path as on the host.
==
::::

The uninstallation removes only the Docker objects of the SLM:
* the containers of the Docker Compose project `eclipse-slm` (`COMPOSE_PROJECT_NAME`) and leftover job containers of the
  Ansible Service (label `slm.job-id`)
* the volumes and networks of the Compose project and the network `slm-jobs` of the job containers. **All data of the SLM
  (databases, Vault, Consul, MinIO, ...) is deleted.**
* the images used by the removed containers and the execution environment images of the Ansible Service
  (`ghcr.io/eclipse-slm/ansible-ee-*`), unless an image is still used by another container
* the directories `deployment` and `config` in `INSTALL_DIRECTORY` (the script mode removes the whole `INSTALL_DIRECTORY`)

Other containers, images, volumes and networks of the host as well as the Docker build cache are not touched. The images
of the installer (`ghcr.io/eclipse-slm/slm/installer-*`) are kept and can be removed manually.

To keep the images (e.g. for a fast reinstallation), set `SLM_UNINSTALL_REMOVE_IMAGES=false`: add
`--env SLM_UNINSTALL_REMOVE_IMAGES=false` to the `docker run` command above, or export the variable before running
`./slm-installer.sh --mode uninstall`.

## Components

### Ports
The different components of the stack can be reached under the following ports:
* Ansible Service: [https://myhost.local/ansible-service]() (internally port 9030)
* Consul: [http://myhost.local:8500]()
* Keycloak: [http://myhost.local:7080]()
* Resource Registry: [http://myhost.local:9010]()
* Service Registry: [http://myhost.local:9020]()
* Vault: [http://myhost.local:8200]()
* UI: [http://myhost.local:8080]()

::: warning ATTENTION
**You need to replace `myhost.local` with the hostname of the host where you have installated the Service Lifecycle Management (see section [Install](#install)).**
:::

### Ansible Service
Playbooks of capabilities (formerly executed by AWX) are executed by the `Ansible Service`. The installer sets it up together with its database, a Docker socket proxy and the Docker network `slm-jobs` (job containers run in this network). Notes for operation:

* **Single replica:** run exactly one instance. The service keeps the job queue and the running job containers, and reattaches to them after a restart.
* **Docker access:** the service never mounts the Docker socket. It talks to a `docker-socket-proxy` (internal network, no published port) which allows only containers, images and POST requests. Log streams and container waits last as long as a job, therefore the proxy timeouts are set to 6 hours.
* **Execution environment images:** a capability runs in its own image `ghcr.io/eclipse-slm/ansible-ee-<name>:<capability tag>` (the `image` of its actions) or, without image, in the default image `ghcr.io/eclipse-slm/ansible-ee-base:1.0.0` (`ansible-service.jobs.default-image`; the base image has its own version, independent of the SLM version). The images are pulled by the Docker host on the first job. Hosts without internet access must provide these images in a registry reachable by the Docker host and may only use image names that match `ansible-service.jobs.allowed-image-prefixes` (default `ghcr.io/eclipse-slm/`).
* **Callers and tokens:** jobs may only be created by Resource Management and Service Management (Keycloak clients `resource_management` and `service_management`) with a token of the Keycloak realm. Their access tokens must contain the audience `ansible-service` (audience mapper, set up by the installer). The token issuer must be `https://<SLM_HOSTNAME>/auth/realms/fabos` (no port when Traefik listens on 443): the Ansible Service compares the `iss` claim with `ansible-service.security.allowed-issuers`.
* **Vault:** the service uses the AppRole `ansible-service`. User jobs read secrets (host credentials, `slm_secrets.refs`) with the Vault login of the calling user; secrets returned by a playbook are written to the path given as `secretOutputPath` (restricted to `ansible-service.security.secret-output-prefixes`, default `resources`).

Important configuration properties (Consul KV `config/ansible-service/data`, or environment variables):

| Property / variable | Default | Description |
|---|---|---|
| `server.port` | `9030` | Port (context path `/ansible-service`) |
| `SLM_HOSTNAME` | - | Builds the default allowed issuer `https://<SLM_HOSTNAME>/auth/realms/fabos` and `slm.platform.hostname` |
| `ansible-service.security.allowed-issuers` | `https://<SLM_HOSTNAME>/auth/realms/fabos` | Issuers (one per tenant realm) of accepted callers |
| `ansible-service.security.allowed-client-ids` | `resource_management`, `service_management` | Client ids allowed for every issuer (explicit pairs: `allowed-callers`) |
| `ansible-service.security.audience` | `ansible-service` | Required token audience |
| `ansible-service.security.secret-output-prefixes` | `resources` | Vault locations a job may write its secret outputs to |
| `ansible-service.jobs.parallelism` | `10` | Concurrently running job containers |
| `ansible-service.jobs.default-timeout-minutes` / `max-timeout-minutes` | `20` / `240` | Job timeout |
| `ansible-service.jobs.default-image` | `ghcr.io/eclipse-slm/ansible-ee-base:1.0.0` | Fallback image for actions without `image` (bare base image, no collections; own version, independent of the SLM version) |
| `ansible-service.jobs.allowed-image-prefixes` | see above | Allowed job images |
| `ansible-service.docker.host` / `job-network` | `tcp://docker-socket-proxy:2375` / `slm-jobs` | Docker access |
| `ansible-service.platform.*` | from `SLM_HOSTNAME` and `ANSIBLE_SERVICE_PLATFORM_*` | Public platform information handed to playbooks as `slm.platform` |

The API documentation is available via Swagger at `https://<<your-slm-host>>/ansible-service/swagger-ui/index.html`. #### Notes for a fresh installation
* AWX is no longer part of the stack; there is nothing to configure for it and no migration path is provided. Installations start with an empty database and the capabilities are registered by the Resource Management initializer from `init/capabilities.json`, which references the capability repositories on GitHub by tag (retried every 10 minutes until all are imported). For installations without internet access see [Installations without internet access](/docs/usage/resource-management/capabilities#installations-without-internet-access).
* Release process: the base image `ghcr.io/eclipse-slm/ansible-ee-base` has its own version (`ansible_service/ee/base/VERSION`) and is published by the CI once per version (a published version is never overwritten); the profiler images are published with every SLM release; capability images are published by the capability repositories with their tags (see `RELEASE.md`).
* Vault: the path given by Resource Management as `secretOutputPath` (e.g. `resources/<id>`) must be writable for the identity of the job, and has to lie under `ansible-service.security.secret-output-prefixes`. Host credentials are read from `credentials/*` and capability secrets from `capabilities/*` by the identity of the job.
* Profilers (Ansible Facts, Webcams) are **deferred**: they are not registered at startup, see [Profiler](/docs/usage/resource-management/profiler#deferred).

### Get configuration

Most of the settings and credentials are created automatically during first start of the stack. If you want to access the different components of the Service Lifecycle Management stack you need to export the configuration. Wait until the stack is fully started and all init containers have stopped. Then run the config exporter container:
```
docker-compose up --force-recreate config-exporter
```

It will generate by default a sub-directory `config/_conf_generated` relative to your docker-compose.yml file containing 
the configuration of the setup stack (`slm-config.yml`). If you want another target directory edit in file `config-exporter.yml` 
the host path of this volume:
```
- ./config:/project
```

## Known Issues

### Default Deployment Capabilities missing

By default the SLM setup routine adds deployment capabilities for

- docker
- docker-swarm
- k3s

which are added during the initial startup. In rare cases this adding process fails and consequently no deployment 
capabilities are available in the UI:

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-dc-button-disabled.png' alt="known-issues-missing-dcs-dc-button-disabled">
    <figcaption>Deployment Capability Button disabled because of missing single host deployment capabilities</figcaption>
</figure>

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-cluster-button-disabled.png'>
    <figcaption>Cluster Button disabled because of missing multi host deployment capabilities</figcaption>
</figure>

To fix this start the container `resource-registry-init` again by running:

```
docker-compose up -d resource-registry-init
```

After the container has started and has added the deployment capabilities and it will stop by itself. The capabilities (single 
host and cluster) should be available after reloading the ui:

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-dc-button-enabled.png'>
    <figcaption>Deployment Capability Button enabled</figcaption>
</figure>

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-cluster-button-enabled.png'>
    <figcaption>Cluster Create Button enabled</figcaption>
</figure>

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-cluster-types-available.png'>
    <figcaption>Default Cluster Types available in selection form</figcaption>
</figure>
