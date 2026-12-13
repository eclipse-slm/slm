# Release Process

## Capabilities & Profilers
Ensure that all capabilities and profilers initialized via the [Resource Management Initializer](/init)
use tagged versions rather than branch names. This ensures that  the correct versions are used when creating releases and that changes made to the capabilities 
and profilers after the release do not affect the released version.

## Ansible Execution Environment
* The base image `ghcr.io/eclipse-slm/slm-ansible-service/ee-base:<base version>` (default image of jobs) has its **own
  version** in `ee/base/VERSION` of [eclipse-slm/slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service),
  independent of the SLM version. The CI of that repository pushes it once per version (a published version is never
  overwritten) plus `main` / `latest`. A change of `ee/base/` requires bumping `VERSION`; `ansible-service.jobs.default-image` and the
  capability Dockerfiles move to the new version deliberately. No bump is needed for an SLM release.
* Capability and profiler images `ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>` are built by their repositories
  (`execution-environment/`, reusable workflow `build-execution-environment.yml` of eclipse-slm/slm-ansible-service) for every tag. The
  `image` of an AnsibleAction in the init files (`capabilities.json`, `profiler.json`) uses the same tag as its `ref`,
  so the tag must exist for every repository referenced there.
* `ANSIBLE_SERVICE.EE_VERSION` of the [ansible-collection-slm](https://github.com/eclipse-slm/ansible-collection-slm) follows
  `SLM_VERSION`; it only replaces `${slm.version}` in inline entries of the init files. It does not determine the base image tag.

## Stack and installer
* The images of the third-party components (Keycloak, Consul, Vault, Traefik, ...) are built from
  [eclipse-slm/slm-stack](https://github.com/eclipse-slm/slm-stack) with the version of the upstream component.
* The installer images `ghcr.io/eclipse-slm/slm-installer/*` have the SLM version as tag. For a release, set the version in
  `build/.env`, `slm-installer.sh`, `installer/.env` and `installer/backend/version.py` of
  [eclipse-slm/slm-installer](https://github.com/eclipse-slm/slm-installer) as well, and build the images before the core
  release is deployed to staging (the staging workflow of the core installs this version with the installer image of the
  same version).

## Release Version
+ Create a new release branch from the `develop` branch with the name `release/X.X.X-RELEASE`, where X.X.X is the version number of the release.
* Update the version number in all relevant files (e.g., pom.xml, etc.) from X.X.X-SNAPSHOT to X.X.X-RELEASE.
* Once the release is complete, merge the release branch back into the `main` branch and create a tag for the release (e.g., X.X.X-RELEASE).
* After merging the release branch into `main`, merge it into `develop` and update the version number in the `develop` branch to the next SNAPSHOT 
  version (e.g., X.X.X-SNAPSHOT).
* Create a new release in the GitHub repository for the [core project](https://github.com/eclipse-slm/slm/releases) with the tag X.X.X-RELEASE and include 
release notes that summarize the changes and improvements made in the release.
  The release notes of 1.5.0 (the first release after 2026-12-12) must include the note from the
  [slm-installer README](https://github.com/eclipse-slm/slm-installer#installations-with-installer-images-before-2026-12-12):
  installer images built before 2026-12-12 (including all releases up to 1.4.0) logged passwords, tokens and client
  secrets in plain text, so existing installations should remove the old installer containers and their logs.