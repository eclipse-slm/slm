# Playbook patches of the migrated capability repositories

One patch per repository (`git format-patch`) that migrates the playbook to the `ansible_service` contract (see
`docs/docs/development/playbook-migration.md`): no `inventory_helper`, `slm.*` / `slm_secrets.*` extra vars, hosts by
group (`ssh`, `winssh`, `http`) instead of `all`, results via `set_stats`, no Consul / Vault / MinIO access, the
dependencies of `collections/requirements.yml` and `roles/requirements.yml` are baked into the capability image
(at the time of the patches `ansible_service/ee/capabilities/<slug>`; the image definitions have since moved to
`execution-environment/` of the repositories, see `ansible_service/ee/README.md`). The patches are meant to be applied to the upstream repositories at the
base ref below, which is what `init/capabilities.json` references; afterwards the repositories have to be tagged and
the `ref` in `init/capabilities.json` adjusted.

| Directory | Upstream repository | Base ref | Image slug |
|---|---|---|---|
| `slm-dc-docker` | https://github.com/eclipse-slm/slm-dc-docker | `1.0.6` | `docker` |
| `slm-dc-docker-portainer` | https://github.com/eclipse-slm/slm-dc-docker-portainer | `1.0.0` | `docker-portainer` |
| `slm-cc-base` | https://github.com/eclipse-slm/slm-cc-base | `1.0.1` | `cc-base` |
| `slm-dc-k3s-single` | https://github.com/eclipse-slm/slm-dc-k3s-single | `1.0.0` | `k3s-single` |
| `slm-dc-codesys` | https://github.com/eclipse-slm/slm-dc-codesys | `main` at `01db2d4` | `codesys` |
| `ansible-role-resource-self-description-service` | https://github.com/eclipse-slm/ansible-role-resource-self-description-service | `1.0.0` | `resource-self-description-service` |

Apply:

```shell
git clone https://github.com/eclipse-slm/<repo> && cd <repo>
git checkout -b feature/ansible-service <base ref>
git -c core.autocrlf=false am --keep-cr /path/to/ansible_service/external-patches/playbooks/<repo>/*.patch
```

Highlights: Docker/K3s deploy read the registry credentials from `slm_secrets.refs.docker_registry_<i>`; CODESYS
downloads the application from the pre-signed `slm_secrets.params.application_url` (no boto/MinIO, `ini_file` replaced
by `lineinfile`); Base-Config returns `service_meta.node_exporter_port` and no longer writes Consul (the Prometheus
target role and its molecule scenarios are removed); the Self Description Service takes the platform URLs from
`slm.platform` and the certificate from `slm_secrets.params.resource_certificate` / `resource_private_key` (the last
certificate of the chain is trusted as root CA); Portainer reads the password from `slm_secrets.capability.portainer_password`
and the port from `slm.service_meta.service_port` and uses `docker_compose_v2`.

Verification: `ansible-playbook --syntax-check` of all playbooks (ansible-core 2.17, also inside the built
`ansible-ee-docker` image) and `ansible-lint --profile min`; Docker deploy/undeploy were run with `ansible-runner`
against a local Docker daemon. The Windows branches, Portainer, K3s, CODESYS and the Self Description Service were not
run against real targets.
