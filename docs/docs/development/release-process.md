# Release Process

The authoritative checklist for all repositories is [RELEASE.md](https://github.com/eclipse-slm/slm/blob/develop/RELEASE.md)
in the repository. In short:

- **Versions** follow Semantic Versioning without prefix or suffix: releases `X.Y.Z` (git tag = Maven version = image
  tag = npm version), release candidates `X.Y.Z-rc.N`, development `X.Y.Z-SNAPSHOT`. The SLM version is shared by the
  core and the installer; libraries, services, roles, capabilities and the Ansible collection have their own versions.
- **Components first:** libraries, slm-common, slm-ansible-service, services, roles, capabilities and the Ansible
  collection are tagged before the core, in dependency order.
- **Release candidate:** a release branch `release/<version>` of the core and of slm-installer carries
  `<version>-rc.N`; tagging it publishes the RC and installs it on the staging VM of `main`. `develop` moves to the
  next snapshot at the same time.
- **Release:** the release branch is merged into `main` and tagged `<version>`. CI publishes the Maven artifacts
  (Maven Central), the container images (`ghcr.io/eclipse-slm/...`) and the UI npm package. Publishing the GitHub
  release also publishes the documentation of this version under
  `https://eclipse-slm.github.io/slm/version/<major.minor>/`.

## Continuous integration

| Workflow | Trigger | What it does |
|---|---|---|
| `build-core.yml` | Push to `main`, `develop`, `release/*`, `feature/*`, `fix/*`; pull requests | Builds and tests backend and UI; publishes snapshots (`develop`), release candidates (`X.Y.Z-rc.N` tags on `release/*`), releases (`X.Y.Z` tags on `main`) and branch images; for `develop`, `main` and release candidates it calls the staging workflow of [slm-installer](https://github.com/eclipse-slm/slm-installer), which installs the version on a staging VM and runs the end-to-end tests |
| `build-docs.yml` | Push to `main`, `develop`; published release | Builds and publishes this documentation |
| `cleanup-branch-images.yml` | Deletion of `feature/*` / `fix/*` branches | Deletes the branch images from GHCR |
