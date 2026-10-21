#!/usr/bin/env bash
# Builds (and optionally pushes) the SLM ansible_service Execution Environment. CI-agnostic: only needs docker.
#   ANSIBLE_EE_VERSION  image tag (default: latest)
#   ANSIBLE_EE_IMAGE    repository (default: ghcr.io/eclipse-slm/ansible-ee)
#   PUSH=true           push after the build (docker login to the registry first)
#   EXTRA_TAGS          space separated additional tags, e.g. "1 1.2"
set -euo pipefail
cd "$(dirname "$0")"

IMAGE="${ANSIBLE_EE_IMAGE:-ghcr.io/eclipse-slm/ansible-ee}"
VERSION="${ANSIBLE_EE_VERSION:-latest}"

tags=(-t "${IMAGE}:${VERSION}")
for t in ${EXTRA_TAGS:-}; do tags+=(-t "${IMAGE}:${t}"); done

docker build "${tags[@]}" .

if [ "${PUSH:-false}" = "true" ]; then
  docker push "${IMAGE}:${VERSION}"
  for t in ${EXTRA_TAGS:-}; do docker push "${IMAGE}:${t}"; done
fi
echo "Built ${IMAGE}:${VERSION}"
