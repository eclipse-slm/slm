# Release Process

## Capabilities & Profilers
Ensure that all capabilities and profilers initialized via the [Resource Management Initializer](/init)
use tagged versions rather than branch names. This ensures that  the correct versions are used when creating releases and that changes made to the capabilities 
and profilers after the release do not affect the released version.

## Ansible Execution Environment
* The base image `ghcr.io/eclipse-slm/ansible-ee-base:<base version>` (default image of jobs) has its **own version**
  in [ansible_service/ee/base/VERSION](/ansible_service/ee/base/VERSION), independent of the SLM version. The CI
  (`build-core.yml`) pushes it once per version (a published version is never overwritten) plus `develop` / `latest`.
  A change of `ansible_service/ee/base/` requires bumping `VERSION`; `ansible-service.jobs.default-image` and the
  capability Dockerfiles move to the new version deliberately. No bump is needed for an SLM release.
* Capability and profiler images `ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>` are built by their repositories
  (`execution-environment/`, reusable workflow `.github/workflows/build-execution-environment.yml`) for every tag. The
  `image` of an AnsibleAction in the init files (`capabilities.json`, `profiler.json`) uses the same tag as its `ref`,
  so the tag must exist for every repository referenced there.
* `ANSIBLE_EE_VERSION` in `stack/build/.env` follows `SLM_VERSION` (`ANSIBLE_EE_VERSION=${SLM_VERSION}`); it only
  replaces `${slm.version}` in inline entries of the init files. It does not determine the base image tag.

## Release Version
+ Create a new release branch from the `develop` branch with the name `release/X.X.X-RELEASE`, where X.X.X is the version number of the release.
* Update the version number in all relevant files (e.g., pom.xml, etc.) from X.X.X-SNAPSHOT to X.X.X-RELEASE.
* Once the release is complete, merge the release branch back into the `main` branch and create a tag for the release (e.g., X.X.X-RELEASE).
* After merging the release branch into `main`, merge it into `develop` and update the version number in the `develop` branch to the next SNAPSHOT 
  version (e.g., X.X.X-SNAPSHOT).
* Create a new release in the GitHub repository for the [core project](https://github.com/eclipse-slm/slm/releases) with the tag X.X.X-RELEASE and include 
release notes that summarize the changes and improvements made in the release.