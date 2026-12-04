# SLM Ansible Execution Environments

Container images the `ansible_service` runs its jobs in (`ansible-runner run /runner -p <playbook>`).
**Jobs install nothing at start**: the service does not run `ansible-galaxy`, so everything a playbook uses must be in
its image.

```
ghcr.io/eclipse-slm/ansible-ee-base:<base version>     python 3.12, ansible-core 2.17, ansible-runner 2.4, ssh/git, user 1000:0
ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>            FROM base + the collections, roles, Python packages of one capability or profiler
```

This directory holds only the base image (`<base version>` from [`base/VERSION`](base/VERSION), e.g. `1.0.0`; it is
also the default image of jobs). The images of capabilities and profilers are defined and built **in their
repositories** (see [Capability images](#capability-images); e.g. `ansible-ee-pr-ansible-facts` in
`eclipse-slm/slm-pr-ansible-facts`). CI (`build-core.yml`, job `execution-environments`) builds and pushes the base
image with `build.sh`:

| Event | Base image |
|---|---|
| push to `develop` | `:<base version>` (only if new), `:develop` |
| release | `:<base version>` (only if new), `:latest` |
| branch deploy | `:<branch tag>` (never the version tag) |

## Base image version

The base image has its **own version**, independent of the SLM version: [`base/VERSION`](base/VERSION) (semantic
versioning, starting with `1.0.0`). Capability images and the default image of jobs pin such a version, so a capability
tag always runs on the same base.

* **A published base version is immutable.** Before pushing `ansible-ee-base:<base version>`, `build.sh` checks
  whether the tag already exists in the registry (`docker manifest inspect`). If it does, the version tag is not pushed
  again (log message: bump `base/VERSION`); the moving tags (`develop`, `latest`, branch tag) are pushed anyway. If the
  registry cannot be queried, a push aborts instead of risking an overwrite.
* CI warns (`::warning::`) if files below `base/` changed in the pushed commits without a change of `base/VERSION`
  while that version is already published.
* **Releasing a new base version:** change `base/` and bump `base/VERSION` in the same pull request (patch: package
  updates, minor: compatible additions, major: e.g. new Python or ansible-core major). After the merge to `develop`
  the CI publishes `ansible-ee-base:<new version>`. Then move consumers deliberately: the default image
  `ansible-service.jobs.default-image` (`application.yml`, `ghcr.io/eclipse-slm/ansible-ee-base:1.0.0`) and the
  `ARG BASE_IMAGE` of the capability Dockerfiles (new capability tag).

## Files

| File | Purpose |
|---|---|
| `base/Dockerfile`, `base/requirements.txt` | Base image, no capability specific content |
| `build.sh` | Builds the base image, optional push (retried) |

`ANSIBLE_COLLECTIONS_PATH` and `ANSIBLE_ROLES_PATH` point to the baked-in locations; the job's own `roles/` directory
(from the playbook repository) still takes precedence.

Unreachable hosts fail fast: the base image sets `ANSIBLE_TIMEOUT=10` (SSH connect timeout in seconds) and
`ANSIBLE_SSH_RETRIES=1`. They only affect connecting, not the duration of tasks. Environment variables win over an
`ansible.cfg`; change them in `base/Dockerfile` (or `ENV` of a capability image) if a slow network needs more.

## Build and publish

```bash
./build.sh                                        # base :<base version> (dry run: logs the pushes)
echo "$TOKEN" | docker login ghcr.io -u <user> --password-stdin
EXTRA_TAGS=latest PUSH=true ./build.sh
```

Variables:

| Variable | Meaning |
|---|---|
| `ANSIBLE_EE_BASE_VERSION` | Tag of the base image (default: content of `base/VERSION`) |
| `ANSIBLE_EE_REGISTRY` | Repository namespace (default `ghcr.io/eclipse-slm`) |
| `PUSH=true` | Push after the build; otherwise a dry run that only logs what would be pushed |
| `EXTRA_TAGS` | Additional (moving) tags, e.g. `develop` or a branch tag |
| `BASE_EXTRA_TAGS` | Additional tags as well (kept for compatibility) |
| `PUSH_BASE_VERSION=false` | Never push the version tag of the base image (branch deploys) |

The build needs network access (PyPI). CI publishes the image (see above and `RELEASE.md`).

## How the service picks the image

* Each `AnsibleAction` of a capability may set `image`. In `capability.json` of a capability repository it is
  `"image": "ghcr.io/eclipse-slm/ansible-ee-docker:${capability.version}"`: the git import of Resource Management
  replaces the placeholder with the imported tag, so the image tag is the tag of the capability's playbooks. The
  same holds for `profiler.json` of a profiler repository with the placeholder `${profiler.version}`. The
  initializer still replaces `${slm.version}` in inline entries of its init files (with `ansible-ee.version` /
  `ANSIBLE_EE_VERSION`, else its own version).
* The image must match `ansible-service.jobs.allowed-image-prefixes` (default `ghcr.io/eclipse-slm/`).
* Actions without `image` run in `ansible-service.jobs.default-image`
  (`ghcr.io/eclipse-slm/ansible-ee-base:1.0.0`, overridable), the bare base image without collections or
  roles. A capability whose playbooks only need `ansible.builtin` (e.g. CODESYS) needs no own image.
* `ANSIBLE_EE_VERSION` in `stack/build/.env` equals `SLM_VERSION`; it only resolves `${slm.version}` in inline init
  entries and does not determine the base image version.

## Capability images

A capability that needs collections, roles or Python packages has a directory `execution-environment/` in its
repository:

```
execution-environment/
  Dockerfile          FROM a pinned base version, installs the files below
  requirements.yml    collections (ansible-galaxy format)
  roles.yml           roles
  requirements.txt    Python packages
```

The `Dockerfile` pins the base version (not `develop` or `latest`):

```dockerfile
ARG BASE_IMAGE=ghcr.io/eclipse-slm/ansible-ee-base:1.0.0
FROM ${BASE_IMAGE}
```

It calls the reusable workflow of this repository
([`.github/workflows/build-execution-environment.yml`](../../.github/workflows/build-execution-environment.yml)):

```yaml
jobs:
  execution-environment:
    uses: eclipse-slm/slm/.github/workflows/build-execution-environment.yml@develop
    with:
      image: ansible-ee-<name>
    permissions:
      contents: read
      packages: write
```

A tag `X.Y.Z` of the capability pushes `ghcr.io/eclipse-slm/ansible-ee-<name>:X.Y.Z`, a branch push `:<branch>`, a
pull request only builds. The capability definition references it with `"image": "ghcr.io/eclipse-slm/ansible-ee-<name>:<tag>"`
next to `"ref": "<tag>"`. A capability may use its own workflow instead, as long as the image follows the same
conventions (user `1000:0`, working directory `/runner`, `ansible-runner` on the path) and matches the allowed prefixes.
