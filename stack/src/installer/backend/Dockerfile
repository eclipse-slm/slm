# MinIO no longer ships open-source builds, so the S3 client comes from SILO, the
# community-maintained MinIO fork (pgsty/silo). Its image bundles mcli as a static
# binary for amd64 and arm64; install it under the name mc used by the playbooks.
ARG SILO_IMAGE=docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z
FROM ${SILO_IMAGE} AS silo

FROM ghcr.io/eclipse-slm/ansible:2.17.2

ENV INSTALLER_WORKING_DIR=/ansible/installer/src \
	INSTALLER_PLAYBOOK=install.yml \
	INSTALLER_UNINSTALL_WORKING_DIR=/ansible/installer/src \
	INSTALLER_UNINSTALL_PLAYBOOK=uninstall.yml \
	INSTALLER_ENV_FILE=/env/env.yml \
	INSTALLER_RUNNER_MODE=subprocess \
	INSTALL_DIRECTORY=/opt/eclipse-slm

COPY --from=silo /usr/bin/mcli /usr/local/bin/mc
RUN /usr/local/bin/mc --version

WORKDIR /app/backend

COPY backend /app/backend
RUN pip install --no-cache-dir -e .

WORKDIR /app
COPY backend/entrypoint-api.sh /app/entrypoint-api.sh
RUN chmod +x /app/entrypoint-api.sh

COPY ansible /ansible/installer/src
RUN mkdir -p /env && touch /env/env.override.yml

RUN ansible-galaxy install -r /ansible/installer/src/requirements.yml

WORKDIR /app

# Keep the version used by the playbooks in sync with the image tag. Empty means
# "fall back to backend.version.DEFAULT_SLM_VERSION", the only hardcoded value.
ARG SLM_VERSION=""
ENV INSTALLER_FIXED_SLM_VERSION=${SLM_VERSION}

EXPOSE 8080

ENTRYPOINT ["/app/entrypoint-api.sh"]
