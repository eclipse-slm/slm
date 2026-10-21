# Execution Environment of the SLM ansible_service: ansible-core + ansible-runner with every collection, role and
# Python library the capability / profiler playbooks need, so jobs install nothing at start.
# Build with ./build.sh (see README.md). Keep versions in requirements.* in sync with the capability repositories.
FROM python:3.12-slim

ENV ANSIBLE_COLLECTIONS_PATH=/usr/share/ansible/collections \
    ANSIBLE_ROLES_PATH=/usr/share/ansible/roles \
    ANSIBLE_HOST_KEY_CHECKING=False \
    PIP_NO_CACHE_DIR=1 \
    PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends \
        openssh-client sshpass git ca-certificates rsync \
    && rm -rf /var/lib/apt/lists/*

COPY requirements.txt requirements.yml roles.yml /tmp/ee/
RUN pip install -r /tmp/ee/requirements.txt \
    && mkdir -p "$ANSIBLE_COLLECTIONS_PATH" "$ANSIBLE_ROLES_PATH" \
    && ansible-galaxy collection install -r /tmp/ee/requirements.yml -p "$ANSIBLE_COLLECTIONS_PATH" \
    && ansible-galaxy role install -r /tmp/ee/roles.yml -p "$ANSIBLE_ROLES_PATH" \
    && chmod -R a+rX /usr/share/ansible \
    && rm -rf /tmp/ee /root/.ansible

# Same conventions as the launcher expects (and the test EE): uid 1000 / gid 0, /runner as private data dir and
# working directory; the service starts `ansible-runner run /runner ...` itself (no entrypoint) with HOME=/runner/home.
RUN useradd -u 1000 -g 0 -m runner \
    && mkdir -p /runner \
    && chown 1000:0 /runner \
    && chmod -R g=u /runner
USER 1000:0
WORKDIR /runner
