# Test variant of a capability execution environment: FROM the capability image (<image>:<tag>) plus molecule, the
# molecule docker driver, the docker CLI and the OpenStack / vSphere modules of the VM scenarios on Jenkins, published as
# <image>:<tag>-molecule. Molecule runs the playbooks with exactly the ansible-core, collections, roles and Python
# packages of the runtime image.
# Built by .github/workflows/build-execution-environment.yml and molecule-container-test.yml, see README.md.
#   docker build --build-arg EE_IMAGE=ghcr.io/eclipse-slm/ansible-ee-cc-base:1.1.0 -t ...:1.1.0-molecule .
ARG EE_IMAGE
ARG DOCKER_CLI_IMAGE=docker:29.10.1-cli

FROM ${DOCKER_CLI_IMAGE} AS docker-cli

FROM ${EE_IMAGE}
USER root
# Static docker client for the connection plugin community.docker.docker of the molecule docker driver (rsync for its
# ansible.posix.synchronize is part of the base image)
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY requirements.txt requirements.yml /usr/share/slm/molecule/
# Every package of the runtime image is a constraint: installing the test tools must not up- or downgrade any of them.
RUN set -e; \
    pip list --format=freeze > /tmp/ee-constraints.txt; \
    pip install --no-cache-dir -c /tmp/ee-constraints.txt -r /usr/share/slm/molecule/requirements.txt; \
    pip check; \
    ansible-galaxy collection install -r /usr/share/slm/molecule/requirements.yml -p /usr/share/ansible/molecule-collections; \
    chmod -R a+rX /usr/share/ansible /usr/share/slm; \
    rm -rf /tmp/ee-constraints.txt /root/.ansible /root/.cache
ENV ANSIBLE_COLLECTIONS_PATH=${ANSIBLE_COLLECTIONS_PATH}:/usr/share/ansible/molecule-collections
USER 1000:0
