# Release Process

The authoritative checklist is [RELEASE.md](https://github.com/eclipse-slm/slm/blob/develop/RELEASE.md) in the
repository. In short:

1. **Pin external content.** All capabilities and profilers imported by the Resource Management initializer must
   reference tags instead of branches, so that a release always installs the same playbooks.
2. **Check the execution environment images.** The `image` of every action in the init files (`capabilities.json`,
   `profiler.json`) uses the same tag as its `ref`, so the image `ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>` must
   exist for every referenced repository (built by the repository for each tag). The base image
   `ghcr.io/eclipse-slm/slm-ansible-service/ee-base` is built in [slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service) and has its own version (`ee/base/VERSION` there); it needs no
   bump for an SLM release.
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
| `build-core.yml` | Push to `main`, `develop`, `release/*`, `feature/*`, `fix/*`; pull requests | Builds and tests backend and UI; publishes snapshots (`develop`), releases (tags on `main`) and branch images; for `develop` and `main` it calls the staging workflow of [slm-installer](https://github.com/eclipse-slm/slm-installer), which installs the version on a staging VM and runs the end-to-end tests |
| `build-docs.yml` | Push to `main`, `develop`; published release | Builds and publishes this documentation |
| `build-execution-environment.yml` | Called by capability and profiler repositories | Reusable workflow: builds and pushes the execution environment image `ghcr.io/eclipse-slm/ansible-ee-<name>` of a repository (and its `-molecule` test variant) |
| `molecule-container-test.yml` | Called by capability repositories | Reusable workflow: molecule tests of a capability in containers |
| `cleanup-branch-images.yml` | Deletion of `feature/*` / `fix/*` branches | Deletes the branch images from GHCR |
