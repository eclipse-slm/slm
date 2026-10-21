# SLM Ansible Execution Environment

Container image the `ansible_service` runs its jobs in (`ansible-runner run /runner -p <playbook>`).
It contains ansible-core 2.17, ansible-runner 2.4, Python 3.12 and **all collections, roles and Python
libraries** the capability and profiler playbooks need. **Jobs install nothing at start**: the service
does not run `ansible-galaxy`, so anything a playbook uses must be in this image.

Image: `ghcr.io/eclipse-slm/ansible-ee:<version>`. The service default is
`ansible-service.jobs.default-image` = `ghcr.io/eclipse-slm/ansible-ee:${ANSIBLE_EE_VERSION:latest}`;
the `ANSIBLE_EE_VERSION` environment variable (or the property itself) overrides it.

## Contents

| File | Purpose |
|---|---|
| `Dockerfile` | `python:3.12-slim`, ssh/sshpass/git, runs as `1000:0`, workdir `/runner`, no entrypoint |
| `requirements.txt` | Python packages (ansible-core, ansible-runner, docker, kubernetes, hvac, basyx-python-sdk, ...) |
| `requirements.yml` | Collections, installed to `/usr/share/ansible/collections` |
| `roles.yml` | Roles (docker, python, node_exporter, basyx_server), installed to `/usr/share/ansible/roles` |
| `build.sh` | Build / push script |

`ANSIBLE_COLLECTIONS_PATH` and `ANSIBLE_ROLES_PATH` point to the baked-in locations; the job's own
`roles/` directory (from the playbook repository) still takes precedence.

## Build and publish

```bash
./build.sh                                   # ghcr.io/eclipse-slm/ansible-ee:latest
ANSIBLE_EE_VERSION=1.0.0 ./build.sh          # local build with a version tag
echo "$TOKEN" | docker login ghcr.io -u <user> --password-stdin
ANSIBLE_EE_VERSION=1.0.0 EXTRA_TAGS="1" PUSH=true ./build.sh
```

The build needs network access (PyPI, Ansible Galaxy, GitHub). Publish a version for every SLM release
(see `RELEASE.md`) and set `ANSIBLE_EE_VERSION` of the stack to it.

## Extending

1. Add the collection to `requirements.yml` (pin the version if the capability repository pins it), the role to
   `roles.yml`, Python libraries to `requirements.txt`.
2. Keep it the union of the `collections/requirements.yml` and `roles/requirements.yml` of all capability repositories.
3. Build, push a new version, bump `ANSIBLE_EE_VERSION`.

Custom images are possible via an action's `image` as long as they match
`ansible-service.jobs.allowed-image-prefixes` and follow the same conventions (user `1000:0`, working directory
`/runner`, `ansible-runner` on the path).
