---
next: /docs/getting-started/first-steps/
---

# Installation

The Eclipse Service Lifecycle Management (SLM) is installed as a set of Docker containers on a single host. The
installation is done by the **SLM installer**, a container image that ships an Ansible playbook
([eclipse-slm/ansible-collection-slm](https://github.com/eclipse-slm/ansible-collection-slm)) which renders the Docker
Compose files of all components and starts them in the right order.

## Prerequisites

| Requirement        | Notes                                                                                                         |
|--------------------|---------------------------------------------------------------------------------------------------------------|
| Linux host         | Tested regularly on Ubuntu. The installer talks to the local Docker daemon via `/var/run/docker.sock`.        |
| Docker Engine      | Including the Docker Compose v2 plugin (`docker compose`).                                                    |
| `curl`, `sudo`     | Required by the installer script.                                                                             |
| Resolvable hostname | The hostname you choose (e.g. `slm.local`) must resolve to the host's IP on every client that uses SLM.       |
| Free ports         | `80`, `443` and the ports listed in [Ports and endpoints](/docs/operations/ports-and-endpoints).              |

::: warning Use a lowercase hostname
Use lowercase letters for the hostname (`SLM_HOSTNAME`). Mixed case leads to problems with token validation, because
issuer URLs are compared case-sensitively. `SLM_HOSTNAME` may also be an IP address. The certificate of the SLM names
`SLM_HOSTNAME` and `SLM_IP` (as IP address), so the SLM is reachable by its IP address as well.
:::

::: warning Do not use localhost
`SLM_HOSTNAME` must not be `localhost`, a `*.localhost` name or a loopback address (`127.x.x.x`, `::1`). The SLM
services reach each other through `SLM_HOSTNAME`, and inside a container these names point to the container itself,
so the services cannot start (the UI keeps logging "Keycloak is unavailable", Traefik answers with 502). The
installer stops with an error in this case. For a single-machine setup, use a name such as `slm.local` that resolves
to the host's IP, or the host's IP address.
:::

::: tip Hardware sizing
SLM runs more than 30 containers (identity provider, secret store, AAS infrastructure, databases, backend services).
Plan for a dedicated VM. No official minimum is defined yet.
:::

## Install

::::tabs
== Script (recommended)
The installer script downloads the installer images and asks for the required values (hostname, IP address,
installation directory) if they are not set as environment variables.

**With web UI.** The installer UI leads through the installation: address of the host, features, their settings and the
accounts. Then it shows the progress and, if needed, the log:

```shell
curl -fsSL -o slm-installer.sh https://raw.githubusercontent.com/eclipse-slm/slm-installer/main/slm-installer.sh
chmod +x slm-installer.sh
./slm-installer.sh --mode ui
```

The installer UI is then available at `http://<installer-host>:6060`. When the installation is finished, stop the
installer with **Stop installer**. The installer's REST API is documented at
`http://<installer-host>:6060/api/docs`.

**Without UI (CLI).** Runs the installation and exits when it has finished:

```shell
./slm-installer.sh --mode install
```

Without `--mode` the script shows an interactive menu. The following environment variables are read by the script:

| Variable                 | Default            | Description                                                         |
|--------------------------|--------------------|---------------------------------------------------------------------|
| `SLM_HOSTNAME`           | *(prompted)*       | Hostname under which SLM will be reachable (lowercase!).            |
| `SLM_IP`                 | *(prompted)*       | IP address of the SLM host.                                         |
| `INSTALL_DIRECTORY`      | `/opt/eclipse-slm` | Directory where the generated configuration and Compose files go.   |
| `INSTALLER_MODE`         | –                  | Alternative to `--mode` (`ui`, `install`, `uninstall`).             |
| `INSTALLER_DOWNLOAD_REF` | `develop`          | Git ref used to download the installer UI Compose file.             |
==
== Docker
Set the required variables in your shell:

```sh
export SLM_HOSTNAME=slm.local
export SLM_IP=192.168.1.10
export SLM_VERSION=1.6.0-SNAPSHOT
export INSTALL_DIRECTORY=/opt/eclipse-slm
```

Run the installer container:

```sh
docker run \
  --rm \
  --pull=always \
  --env SLM_HOSTNAME=$SLM_HOSTNAME \
  --env SLM_IP=$SLM_IP \
  --env SLM_VERSION=$SLM_VERSION \
  --env INSTALL_DIRECTORY=$INSTALL_DIRECTORY \
  --volume /var/run/docker.sock:/var/run/docker.sock \
  --volume $INSTALL_DIRECTORY:/install \
  --volume $INSTALL_DIRECTORY:$INSTALL_DIRECTORY \
  --add-host $SLM_HOSTNAME:host-gateway \
  ghcr.io/eclipse-slm/slm-installer/installer-api:$SLM_VERSION \
  install
```

* `--volume $INSTALL_DIRECTORY:$INSTALL_DIRECTORY`: the install directory must be mounted under **the same path** as on the
  host. The installer writes the configuration files to `INSTALL_DIRECTORY` and starts the SLM containers via the Docker
  socket of the host, so the bind mounts of these containers refer to paths on the host.
* `--add-host $SLM_HOSTNAME:host-gateway` (optional): the installer calls the services of the SLM via `SLM_HOSTNAME`. The
  option is only needed if `SLM_HOSTNAME` cannot be resolved via DNS from inside a container (e.g. a name that is only
  defined in `/etc/hosts` of the host, like `slm.local`).

To [customize the installation](/docs/operations/configuration), mount an override file into the container:
`--volume $PWD/env.override.yml:/env/env.override.yml`.
==
::::

When the installer has finished, it prints the **Consul master token** and the installation directory. Keep the token,
you need it e.g. for the [development environment](/docs/development/development-environment).

## After the installation

| What              | URL                                     | Default credentials        |
|-------------------|-----------------------------------------|----------------------------|
| SLM web UI        | `https://<SLM_HOSTNAME>/`               | `fabos` / `password`       |
| Keycloak admin    | `https://<SLM_HOSTNAME>/auth`           | `admin` / `password`       |

::: danger Change the default passwords
The default credentials are intended for evaluation only. Change them before you make SLM accessible to other users.
:::

SLM creates its own certificate authority. Until you trust the SLM root CA, your browser shows a certificate warning,
see [HTTPS and certificates](/docs/operations/https-and-certificates).

Continue with the [First Steps](/docs/getting-started/first-steps/) tutorial to deploy your first service.

### What the installer creates

```text
/opt/eclipse-slm/            # INSTALL_DIRECTORY
├── env.yml                  # fully merged installer configuration
├── config/                  # configuration files mounted into containers
└── deployment/              # generated Docker Compose files + .env
    ├── .env                 # COMPOSE_PROJECT_NAME, CONSUL_MASTER_TOKEN
    ├── traefik.yml
    ├── aas.yml
    ├── slm.yml
    └── ...
```

All containers belong to the Compose project `eclipse-slm` and are named `eclipse-slm-<service>-1`. Generated secrets
(database passwords, API keys, client secrets) are stored in the Consul key/value store, the OpenBao (Vault) root token is stored
inside the `vault` container.

## Uninstall

::::tabs
== Script
```sh
./slm-installer.sh --mode uninstall
```
The script removes all SLM containers and volumes and finally deletes the installation directory.
==
== Docker
Set in your current shell the environment variables `SLM_VERSION` (tag of the installer image) and `INSTALL_DIRECTORY`
(the install directory used for the installation), e.g.:
```sh
export SLM_VERSION=1.6.0-SNAPSHOT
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
  ghcr.io/eclipse-slm/slm-installer/installer-api:$SLM_VERSION \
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
  (databases, Vault, Consul, SILO, ...) is deleted.**
* the images used by the removed containers and the execution environment images of the Ansible Service
  (`ghcr.io/eclipse-slm/ansible-ee-*`), unless an image is still used by another container
* the directories `deployment` and `config` in `INSTALL_DIRECTORY` (the script mode removes the whole `INSTALL_DIRECTORY`)

Other containers, images, volumes and networks of the host as well as the Docker build cache are not touched. The images
of the installer (`ghcr.io/eclipse-slm/slm/installer-*`) are kept and can be removed manually.

To keep the images (e.g. for a fast reinstallation), set `SLM_UNINSTALL_REMOVE_IMAGES=false`: add
`--env SLM_UNINSTALL_REMOVE_IMAGES=false` to the `docker run` command above, or export the variable before running
`./slm-installer.sh --mode uninstall`.

::: danger
Uninstalling deletes all data of the SLM instance (resources, service offerings, credentials, users).
:::

## Kubernetes

Running the SLM itself on Kubernetes is not supported at the moment; there is no Helm chart. Use the Docker based
installation. Kubernetes clusters can still be managed by the SLM as deployment targets for services.

## Next steps

- [First Steps](/docs/getting-started/first-steps/): add a device and deploy a first service
- [Configuration](/docs/operations/configuration): customize the installation
- [Ansible Service](/docs/operations/ansible-service): job execution, execution environment images, installations
  without internet access
- [Troubleshooting](/docs/operations/troubleshooting): known issues and how to debug failing jobs
