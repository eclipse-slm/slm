# Release Process

The authoritative checklist is [RELEASE.md](https://github.com/eclipse-slm/slm/blob/develop/RELEASE.md) in the
repository. In short:

1. **Pin external content.** All capabilities and profilers imported by the Resource Management initializer must
   reference tags instead of branches, so that a release always installs the same playbooks.
2. **Release the AWX execution environment**
   ([eclipse-slm/awx-execution-environment](https://github.com/eclipse-slm/awx-execution-environment)) and reference the
   released version in SLM.
3. **Create a release branch** `release/<version>` from `develop` and change the version from `-SNAPSHOT` to the release
   version.
4. **Merge into `main` and tag** the release. CI builds and publishes the Maven artifacts (Maven Central), the container
   images (`ghcr.io/eclipse-slm/...`) and the UI npm package.
5. **Merge back into `develop`** and set the next `-SNAPSHOT` version.
6. **Publish a GitHub release** with release notes. Publishing the release also publishes the documentation of this
   version under `https://eclipse-slm.github.io/slm/version/<major.minor>/`.

## Continuous integration

| Workflow | Trigger | What it does |
|---|---|---|
| `build-core.yml` | Push to `main`, `develop`, `release/*`, `feature/*`, `fix/*`; pull requests | Builds and tests backend and UI; publishes snapshots (`develop`), releases (tags on `main`) and branch images; deploys `develop`/`main` to a staging VM and runs the end-to-end tests |
| `build-stack.yml` | Push to `main`, `develop`, `release/*` | Builds the images of the stack (Keycloak, Consul, Vault, Traefik, Prometheus, AAS broker/GUI, installer, config exporter) |
| `build-docs.yml` | Push to `main`, `develop`; published release | Builds and publishes this documentation |
| `cleanup-branch-images.yml` | Deletion of `feature/*` / `fix/*` branches | Deletes the branch images from GHCR |
