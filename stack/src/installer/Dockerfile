# MinIO no longer ships open-source builds, so the S3 client comes from SILO, the
# community-maintained MinIO fork (pgsty/silo). Its image bundles mcli as a static
# binary for amd64 and arm64; install it under the name mc used by the playbooks.
ARG SILO_IMAGE=docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z
FROM ${SILO_IMAGE} AS silo

FROM ghcr.io/eclipse-slm/ansible:2.17.2

ENV CONSUL_URL=http://consul:8500 \
    CONSUL_TOKEN=bOKGjerhQcCsjphbg3Wqg40r \
    VAULT_URL=http://vault:8200 \
    DEPLOYMENT_HOST_HOSTNAME=localhost \
    ANSIBLE_CMD_PARAMETERS="-v"

COPY --from=silo /usr/bin/mcli /usr/local/bin/mc
RUN /usr/local/bin/mc --version

COPY src /src
RUN mkdir -p /env && touch /env/env.override.yml

WORKDIR src

RUN ansible-galaxy install -r requirements.yml

CMD ansible-playbook main.yml $ANSIBLE_CMD_PARAMETERS
