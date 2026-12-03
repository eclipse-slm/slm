# SLM Ansible Execution Environments

Container images the `ansible_service` runs its jobs in (`ansible-runner run /runner -p <playbook>`).
**Jobs install nothing at start**: the service does not run `ansible-galaxy`, so everything a playbook uses must be in
its image. Therefore every capability has **its own minimal image**:

```
ghcr.io/eclipse-slm/ansible-ee-base:<version>                 python 3.12, ansible-core 2.17, ansible-runner 2.4, ssh/git, user 1000:0
ghcr.io/eclipse-slm/ansible-ee-<capability>:<version>         FROM base + the capability's collections, roles, Python packages
```

`<version>` is the SLM release version (`SLM_VERSION`, e.g. `1.5.0-SNAPSHOT`).

| Directory in `capabilities/` | Image | Used by |
|---|---|---|
| `docker` | `ansible-ee-docker` | capability Docker (`slm-dc-docker`) |
| `docker-portainer` | `ansible-ee-docker-portainer` | capability Portainer |
| `cc-base` | `ansible-ee-cc-base` | capability Base-Config |
| `k3s-single` | `ansible-ee-k3s-single` | capability K3s-single |
| `k3s` | `ansible-ee-k3s` | cluster capability K3s (`slm-dc-k3s`) |
| `docker-swarm` | `ansible-ee-docker-swarm` | cluster capability Docker-Swarm (`slm-dc-docker-swarm`) |
| `k8s` | `ansible-ee-k8s` | cluster capability Kubernetes (`slm-dc-k8s`) |
| `codesys` | `ansible-ee-codesys` | capability CODESYS |
| `resource-self-description-service` | `ansible-ee-resource-self-description-service` | capability Self Description Service |
| `pr-ansible-facts`, `pr-webcams` | `ansible-ee-pr-ansible-facts`, `ansible-ee-pr-webcams` | profilers |

Each directory holds `requirements.yml` (collections), `roles.yml` and `requirements.txt` with **only** what that
capability's playbooks need (see the `collections/requirements.yml` and `roles/requirements.yml` of its repository).

## Files

| File | Purpose |
|---|---|
| `base/Dockerfile`, `base/requirements.txt` | Base image, no capability specific content |
| `Dockerfile.capability` | Generic capability image, build args `BASE_IMAGE` and `CAPABILITY` |
| `capabilities/<slug>/` | Package lists of one capability |
| `build.sh` | Builds base and all (or selected) capability images, optional push |

`ANSIBLE_COLLECTIONS_PATH` and `ANSIBLE_ROLES_PATH` point to the baked-in locations; the job's own `roles/` directory
(from the playbook repository) still takes precedence.

Unreachable hosts fail fast: the base image sets `ANSIBLE_TIMEOUT=10` (SSH connect timeout in seconds) and
`ANSIBLE_SSH_RETRIES=1`. They only affect connecting, not the duration of tasks. Environment variables win over an
`ansible.cfg`; change them in `base/Dockerfile` (or `ENV` of a capability image) if a slow network needs more.

## Build and publish

```bash
./build.sh                                        # base + all capabilities, tag $SLM_VERSION or latest
ANSIBLE_EE_VERSION=1.5.0-RELEASE ./build.sh       # all images with a release tag
./build.sh docker cc-base                         # base + selected capabilities
echo "$TOKEN" | docker login ghcr.io -u <user> --password-stdin
ANSIBLE_EE_VERSION=1.5.0-RELEASE PUSH=true ./build.sh
```

Variables: `ANSIBLE_EE_VERSION`, `ANSIBLE_EE_REGISTRY` (default `ghcr.io/eclipse-slm`), `PUSH`, `EXTRA_TAGS`, `SKIP_BASE`.
The build needs network access (PyPI, Ansible Galaxy, GitHub). Publish all images for every SLM release (see `RELEASE.md`).

## How the service picks the image

* Each `AnsibleAction` in the Resource Management init files (`init/capabilities.json`, `init/profiler.json`) sets
  `image: ghcr.io/eclipse-slm/ansible-ee-<capability>:${slm.version}`. The initializer replaces `${slm.version}`
  with `ansible-ee.version` / `ANSIBLE_EE_VERSION` if set, otherwise with its own application version.
* The image must match `ansible-service.jobs.allowed-image-prefixes` (contains `ghcr.io/eclipse-slm/`).
* `ansible-service.jobs.default-image` (`ghcr.io/eclipse-slm/ansible-ee-base:${ANSIBLE_EE_VERSION:latest}`) is a
  **fallback only** for actions without an image. It is the bare base image and contains no collections or roles,
  so shipped capabilities must not rely on it.
* `ANSIBLE_EE_VERSION` in `stack/build/.env` equals `SLM_VERSION`.

## Adding a capability

1. Create `capabilities/<slug>/` with `requirements.yml`, `roles.yml`, `requirements.txt` (empty lists are fine).
2. Set `image` of its actions to `ghcr.io/eclipse-slm/ansible-ee-<slug>:${slm.version}`.
3. `./build.sh <slug>` to verify.

Custom images are possible via an action's `image` as long as they match the allowed prefixes and follow the same
conventions (user `1000:0`, working directory `/runner`, `ansible-runner` on the path).
