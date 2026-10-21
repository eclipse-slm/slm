# Release Process

## Capabilities & Profilers
Ensure that all capabilities and profilers initialized via the [Resource Management Initializer](/init)
use tagged versions rather than branch names. This ensures that  the correct versions are used when creating releases and that changes made to the capabilities 
and profilers after the release do not affect the released version.

## Ansible Execution Environment
* Every capability (and profiler) has its own job image `ghcr.io/eclipse-slm/ansible-ee-<capability>:<version>`, built on
  `ghcr.io/eclipse-slm/ansible-ee-base:<version>` from [ansible_service/ee](/ansible_service/ee). The version is the SLM release version.
* Build and publish base and all capability images for the release version:
  `ANSIBLE_EE_VERSION=X.X.X-RELEASE PUSH=true ansible_service/ee/build.sh` (log in to ghcr.io first).
* The `image` of each AnsibleAction in the [init files](/init) uses `${slm.version}`, which the initializer replaces with the
  release version, so the tag must exist for every image referenced there. A new capability needs a directory in
  `ansible_service/ee/capabilities/` containing exactly the collections, roles and Python packages of its playbooks at the released tags.
* `ANSIBLE_EE_VERSION` in `stack/build/.env` follows `SLM_VERSION` (`ANSIBLE_EE_VERSION=${SLM_VERSION}`); no separate bump is needed.

## Release Version
+ Create a new release branch from the `develop` branch with the name `release/X.X.X-RELEASE`, where X.X.X is the version number of the release.
* Update the version number in all relevant files (e.g., pom.xml, etc.) from X.X.X-SNAPSHOT to X.X.X-RELEASE.
* Once the release is complete, merge the release branch back into the `main` branch and create a tag for the release (e.g., X.X.X-RELEASE).
* After merging the release branch into `main`, merge it into `develop` and update the version number in the `develop` branch to the next SNAPSHOT 
  version (e.g., X.X.X-SNAPSHOT).
* Create a new release in the GitHub repository for the [core project](https://github.com/eclipse-slm/slm/releases) with the tag X.X.X-RELEASE and include 
release notes that summarize the changes and improvements made in the release.