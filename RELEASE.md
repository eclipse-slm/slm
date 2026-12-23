# Release Process

This is the release checklist of **Eclipse SLM** across all repositories. The other repositories only link here.

## Version scheme

All repositories use [Semantic Versioning](https://semver.org) without prefix or suffix:

| Kind | Version | Example | Where |
|---|---|---|---|
| Release | `X.Y.Z` | `1.5.0` | git tag = Maven version = image tag = npm version |
| Release candidate | `X.Y.Z-rc.N` | `1.5.0-rc.1` | only for the **SLM version** (core and installer), see below |
| Development | `X.Y.Z-SNAPSHOT` | `1.6.0-SNAPSHOT` | `develop` / `main` of every repository; npm `X.Y.Z-snapshot.<run>` (dist-tag `next`) |
| Branch build | branch name with `/` -> `-` | `feature-xyz` | images of `feature/*` and `fix/*` |

- No `v` prefix and no `-RELEASE` suffix (used up to `1.4.0-RELEASE` for the core artifacts and images; the git tag
  was already `1.4.0`). SemVer tools (Dependabot, npm, Galaxy, Docker metadata) treat `-RELEASE` as a pre-release that
  sorts *before* `X.Y.Z`.
- RCs are `-rc.N` (lower case, dot, number from 1) so that `rc.10` sorts after `rc.2`. An RC is never overwritten:
  a fix leads to `rc.N+1`.
- Published versions are immutable (Maven Central, GHCR, npm). A broken release is fixed by a patch release.

### The SLM version and component versions

The **SLM version** is the version of [eclipse-slm/slm](https://github.com/eclipse-slm/slm) (`<revision>` in the root
pom) and of the installer that installs it ([eclipse-slm/slm-installer](https://github.com/eclipse-slm/slm-installer),
`SLM_VERSION`). All other repositories have their **own** version and are released
before the core, in dependency order, directly as `X.Y.Z` (no RCs; a problem found in the RC test leads to a patch
release of the component and the next RC):

| Repository | Version | How it is released |
|---|---|---|
| [vault-client](https://github.com/eclipse-slm/vault-client), [consul-client](https://github.com/eclipse-slm/consul-client), [aas-sdk](https://github.com/eclipse-slm/aas-sdk), [slm-common](https://github.com/eclipse-slm/slm-common) | own | tag `X.Y.Z` on a commit of `main` with version `X.Y.Z-SNAPSHOT`; `release.yml` sets the version from the tag, publishes to Maven Central and creates the GitHub release. Then raise `main` to the next snapshot |
| [slm-ansible-service](https://github.com/eclipse-slm/slm-ansible-service) | own (`ee/base/VERSION`: own scheme `<ansible-core>-<n>`) | commit `<revision>X.Y.Z` on `main`, push the tag `X.Y.Z` **first**, then `main`: `build.yml` publishes Maven artifacts and the image `ansible-service:X.Y.Z`. Then commit the next snapshot |
| [information-receiving-service](https://github.com/eclipse-slm/information-receiving-service), [slm-monitoring-prometheus-aas](https://github.com/eclipse-slm/slm-monitoring-prometheus-aas), [resource-self-description-service](https://github.com/eclipse-slm/resource-self-description-service) | own | commit the release version in the pom on `main` (the image tag is the pom version), tag `X.Y.Z`, then commit the next snapshot |
| `slm-ansible-role-*`, capabilities `slm-dc-*`, profilers `slm-pr-*` | own | tag `X.Y.Z` on `main`; capability/profiler repositories build `ansible-ee-<name>:X.Y.Z` for the tag |
| [driver-tcpip](https://github.com/eclipse-slm/driver-tcpip) | own | tag `X.Y.Z` on `main`; `build.yml` publishes the image `driver-tcpip:X.Y.Z`. slm-installer pins it |
| [ansible-collection-slm](https://github.com/eclipse-slm/ansible-collection-slm) | own (`galaxy.yml`) | branch `release/X.Y.Z` from `main`, pin the released images, set `version` in `galaxy.yml`, tag `X.Y.Z` there; `main` keeps the snapshot images for the staging of `develop` |
| [slm-stack](https://github.com/eclipse-slm/slm-stack) | upstream version of each image | not part of a release; the collection pins the images |

## Checklist

Replace `1.5.0` / `1.6.0` below with the release and the next version. Each step names the workflow that runs.

### 1. Prepare and freeze

- [ ] Announce a freeze: no merges into `develop` of slm and into `main` of the component repositories
      until their tag is set. Dependabot auto-merges run on Saturdays: plan the component tags before or check them.
- [ ] `develop` of slm and `main` of slm-installer are green (Build Core incl. staging).
- [ ] Find the components with changes since their last tag: `git log <last tag>..origin/main` per repository.

### 2. Release the components (dependency order)

During development the repositories may depend on each other's SNAPSHOTs (e.g. slm `develop` on an aas-sdk
`X.Y.Z-SNAPSHOT`); not every change needs a release. A release must not contain any SNAPSHOT: this step replaces them
all. The root POM of slm enforces it (`requireReleaseDeps`, only when `<revision>` is not a SNAPSHOT), so the build of
an RC or release fails while one is left.

0. [ ] List the SNAPSHOT dependencies of `develop`: `grep -n SNAPSHOT pom.xml` (properties such as `aas.sdk.version`,
       `slm.common.version`, `ansible.service.version`) and `roles/env/defaults/main.yml` of ansible-collection-slm.
       Every component found there is released below and its version pinned.
1. [ ] Libraries: vault-client, consul-client, aas-sdk (only if changed).
2. [ ] slm-common (uses the library releases; no `-SNAPSHOT` dependency is allowed in a release build).
3. [ ] slm-ansible-service (uses slm-common).
4. [ ] information-receiving-service, slm-monitoring-prometheus-aas (use aas-sdk); other services only if their images
       are pinned in the collection.
5. [ ] Ansible roles the installer requires (`installer/ansible/requirements.yml` of slm-installer): tag every role
       with changes.
6. [ ] Capabilities and profilers referenced in `resource_management.service.initializer/src/main/resources/init`
       (`capabilities.json`, `profiler.json`): tag the repositories with changes, wait for their `ansible-ee-<name>` image,
       update `ref` and `image` (same tag) and `ProfilerInitRunnerTest`. The base image `ee-base` needs no bump.
7. [ ] driver-tcpip (only if changed): tag it, wait for the image, then raise the version in
       `installer/backend/features.yml` of slm-installer (`main`) and in `docs/docs/operations/configuration.md` of slm.
8. [ ] ansible-collection-slm: on `release/X.Y.Z` (from `main`) pin the images of step 3/4 in
       `roles/env/defaults/main.yml` (`ANSIBLE_SERVICE_VERSION`, IRS, monitoring; `grep SNAPSHOT` may only find unused
       entries), set `galaxy.yml` `version`, tag `X.Y.Z` on that branch.

### 3. Release branches and release candidate

1. [ ] slm: raise the component versions on `develop` (`slm.common.version`, `ansible.service.version`,
       `aas.sdk.version`, `vault.client.version`, `consul.client.version` in the root pom).
2. [ ] slm: branch `release/1.5.0` from `develop`, run `.github/scripts/set-version.sh 1.5.0-rc.1` (pom, UI image,
       OpenAPI specs of the services, installation docs).
3. [ ] slm-installer: branch `release/1.5.0` from `main`, run `build/set-slm-version.sh 1.5.0-rc.1` and pin the collection
       and all roles in `installer/ansible/requirements.yml` to their tags. The push builds the installer images
       `1.5.0-rc.1` (`build.yml`). Tag `1.5.0-rc.1` once they are on ghcr.io: the staging of the core takes the system
       tests from this tag.
4. [ ] Open `develop` again, in this order: `build/set-slm-version.sh 1.6.0-SNAPSHOT` on slm-installer `main` (wait for
       its images, the staging of `develop` needs them), then `.github/scripts/set-version.sh 1.6.0-SNAPSHOT` on slm
       `develop`. Bump the Molecule scenarios of ansible-collection-slm (`SLM_VERSION`) too. End the freeze.
5. [ ] slm: tag `1.5.0-rc.1` on the release branch and push the tag **before** the branch (or start Build Core by hand on
       `release/1.5.0` afterwards). Build Core checks tag = revision, publishes Maven artifacts, images and npm (dist-tag
       `rc`) and installs the RC on the staging VM of `main`.
6. [ ] Create a GitHub **pre-release** `1.5.0-rc.1` with the draft release notes.
7. [ ] Test: staging of `main` green, plus a fresh installation with the installer `1.5.0-rc.1` on a test VM.
       A fix goes to the release branch (and `develop`) and leads to `rc.2`.

### 4. Final release

1. [ ] slm-installer: `build/set-slm-version.sh 1.5.0` on `release/1.5.0`, push, wait for the images `1.5.0` on ghcr.io,
       tag `1.5.0`. First, because the staging of the core installs the installer image of the same version. The release
       branch stays as maintenance branch; `main` keeps the next snapshot and unpinned roles.
2. [ ] slm: `.github/scripts/set-version.sh 1.5.0` on `release/1.5.0`, merge it into `main` with a merge commit (no
       squash), tag `1.5.0` on that commit and push the tag **before** `main`. Build Core publishes the release (Maven
       Central, images, npm `latest`) and installs it on the staging VM of `main`.
3. [ ] GitHub releases (see below): the full release `1.5.0` in slm (marked latest; publishes the documentation of `1.5`
       via `build-docs.yml`), short releases in slm-installer and ansible-collection-slm (if it got a new version).
4. [ ] Merge `main` back into `develop` (keep `1.6.0-SNAPSHOT`).
5. [ ] Patch releases (`1.5.1`) are made from `release/1.5.0` of slm and slm-installer with the same steps.

### GitHub releases

| Repository | GitHub release |
|---|---|
| slm | The release with the full notes: highlights, **breaking changes** (an SLM is installed fresh, there is no upgrade of an existing installation), the component versions of the release, the installer command. RCs as pre-release |
| slm-installer | Short: the download command of `slm-installer.sh` from the tag and a link to the release of slm (`gh release create X.Y.Z --notes ...`) |
| ansible-collection-slm | Generated notes (`--generate-notes`, changes since the previous tag) plus a link to the release of slm |
| Libraries, slm-common | Created by their `release.yml` |
| slm-ansible-service, information-receiving-service, slm-monitoring-prometheus-aas | `gh release create X.Y.Z --verify-tag --generate-notes` after the tag |
| Roles, capabilities, profilers | None: they are referenced by tag only |

### Release notes of 1.5.0

- Must include the note from the
  [slm-installer README](https://github.com/eclipse-slm/slm-installer#installations-with-installer-images-before-2026-12-12):
  installer images built before 2026-12-12 (including all releases up to 1.4.0) logged passwords, tokens and client
  secrets in plain text, so existing installations should remove the old installer containers and their logs.

## Notes on the build chain

- The installer images `ghcr.io/eclipse-slm/slm-installer/*` carry the SLM version as tag and install the collection
  and the roles at image build time, so a role or collection fix reaches an installation only with a new installer
  image. Build the installer images of a version before Build Core of the core deploys it to staging (the staging
  workflow uses the installer image with the same version).
- `ANSIBLE_SERVICE.EE_VERSION` of the collection follows `SLM_VERSION`; it only replaces `${slm.version}` in inline
  entries of the init files and does not determine the base image tag.
- The images of the third-party components (Keycloak, Consul, OpenBao, Traefik, ...) come from slm-stack with the
  upstream version and are pinned in the collection (`stack-versions.yml` checks the pins).
- Maven Central validates every published POM: name, description, url, licenses, developers and scm must be present.
  The repositories flatten their POMs (`${revision}`), so `flatten-maven-plugin` must run with `flattenMode` `ossrh`
  (the default mode drops these elements) and every module needs its own `<name>` (it is not inherited). A rejected
  deployment publishes nothing, so the tag can be set again after the fix.
