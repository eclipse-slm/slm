<p align="center">
  <img src="docs/public/img/logo.svg" alt="Eclipse SLM" width="420">
</p>

<p align="center">
  <b>Eclipse Service Lifecycle Management</b><br>
  Manage software services on the shop floor – from release to retirement.
</p>

<p align="center">
  <a href="https://eclipse-slm.github.io/slm/">Website &amp; Documentation</a> ·
  <a href="https://eclipse-slm.github.io/slm/docs/getting-started/installation">Installation</a> ·
  <a href="https://github.com/eclipse-slm/slm/releases">Releases</a> ·
  <a href="https://github.com/eclipse-slm/slm/issues">Issues</a> ·
  <a href="https://projects.eclipse.org/projects/dt.slm">Eclipse Project</a>
</p>

| Branch      | Core | Stack | Docs |
|-------------|------|-------|------|
| **main**    | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-core.yml/badge.svg) | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-stack.yml/badge.svg) | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-docs.yml/badge.svg) |
| **develop** | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-core.yml/badge.svg?branch=develop) | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-stack.yml/badge.svg?branch=develop) | ![](https://github.com/eclipse-slm/slm/actions/workflows/build-docs.yml/badge.svg?branch=develop) |

## About

The Eclipse Service Lifecycle Management (SLM) manages software services – including AI services – in production
environments over their whole lifecycle: release, deployment, operation and decommissioning.

- **Resource management** – onboard edge devices, servers and clusters manually, by network discovery or by import;
  manage remote access, capabilities, profilers and firmware updates.
- **Service catalog** – service vendors publish versioned offerings (via wizard or from Git tags) with configurable
  options and requirements; users order them in a self-service portal.
- **Automated deployment** – requirements of a service are matched against the capabilities of the resources; pluggable,
  Ansible-based deployment capabilities deploy Docker containers, Docker Compose stacks, Kubernetes manifests or
  CODESYS applications.
- **Digital twins** – resources and services are described with the Asset Administration Shell (AAS), powered by
  [Eclipse BaSyx](https://eclipse.dev/basyx/).
- **Secure by design** – Keycloak single sign-on, Vault-backed credential management, internal PKI with automatic TLS.

SLM was initially developed in the [FabOS research project](https://www.fab-os.org) and transferred to the Eclipse
Foundation after version 1.2.0.

## Quick start

On a Linux host with Docker:

```sh
curl -fsSL -o slm-installer.sh https://raw.githubusercontent.com/eclipse-slm/slm/develop/stack/installer/slm-installer.sh
chmod +x slm-installer.sh
./slm-installer.sh --mode ui
```

Open the installer UI at `http://<host>:6060`, start the installation and log in to `https://<SLM_HOSTNAME>/` afterwards.
See the [installation guide](https://eclipse-slm.github.io/slm/docs/getting-started/installation) and the
[first steps tutorial](https://eclipse-slm.github.io/slm/docs/getting-started/first-steps/).

## Repository structure

| Folder | Content |
|---|---|
| `platform_management`, `resource_management`, `service_management`, `ansible_service`, `notification_service`, `information_service` | Backend services (Spring Boot, Java/Kotlin) |
| `common` | Shared libraries |
| `ui` | Web UI (Vue 3, Vuetify) |
| `stack` | Images of the infrastructure stack, installer, config exporter |
| `tests` | End-to-end tests |
| `docs` | Documentation and website (VitePress) |

## Build

```sh
mvn clean install -Ddocker.image.skip=true
```

Requires JDK 21, Maven and – for integration tests – Docker. Details are in the
[development guide](https://eclipse-slm.github.io/slm/docs/development/development-environment).

## Contributing

Contributions are welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md). Security vulnerabilities are reported as
described in [SECURITY.md](SECURITY.md).

## License

Eclipse SLM is licensed under the [Apache License 2.0](LICENSE).
