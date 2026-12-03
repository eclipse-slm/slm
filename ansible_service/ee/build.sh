#!/usr/bin/env bash
# Builds (and optionally pushes) the SLM ansible_service Execution Environments kept in this repository: the base image
# `ansible-ee-base` (also the default image of jobs) and one image `ansible-ee-<name>` per directory in capabilities/
# (currently the profilers). Capability images are built by the capability repositories themselves (see README.md).
# CI-agnostic: only needs docker.
#
#   ./build.sh                      base + all images of capabilities/
#   ./build.sh pr-webcams           base + the selected images (directory names in capabilities/)
#
#   ANSIBLE_EE_VERSION  image tag; equals the SLM release version (default: SLM_VERSION, else `latest`)
#   ANSIBLE_EE_REGISTRY repository namespace (default: ghcr.io/eclipse-slm)
#   PUSH=true           push after the build (docker login to the registry first)
#   EXTRA_TAGS          space separated additional tags for every image, e.g. "1 1.2"
#   SKIP_BASE=true      do not rebuild the base image (it must exist for ANSIBLE_EE_VERSION)
set -euo pipefail
cd "$(dirname "$0")"

REGISTRY="${ANSIBLE_EE_REGISTRY:-ghcr.io/eclipse-slm}"
VERSION="${ANSIBLE_EE_VERSION:-${SLM_VERSION:-latest}}"
BASE="${REGISTRY}/ansible-ee-base"

if [ "$#" -gt 0 ]; then
  capabilities=("$@")
else
  capabilities=()
  for d in capabilities/*/; do capabilities+=("$(basename "$d")"); done
fi
for c in "${capabilities[@]}"; do
  [ -d "capabilities/$c" ] || { echo "Unknown capability '$c' (no directory capabilities/$c)" >&2; exit 1; }
done

push() { # <image:tag>; ghcr.io sporadically answers "unknown blob" for layers that were just pushed, so retry
  local attempt
  for attempt in 1 2 3; do
    docker push "$1" && return 0
    [ "$attempt" -lt 3 ] || { echo "Push of $1 failed" >&2; return 1; }
    echo "Push of $1 failed (attempt $attempt), retrying"; sleep $((attempt * 10))
  done
}

build() { # <image> <extra docker build args...>
  local image="$1"; shift
  local tags=(-t "${image}:${VERSION}")
  for t in ${EXTRA_TAGS:-}; do tags+=(-t "${image}:${t}"); done
  docker build "${tags[@]}" "$@"
  if [ "${PUSH:-false}" = "true" ]; then
    push "${image}:${VERSION}"
    for t in ${EXTRA_TAGS:-}; do push "${image}:${t}"; done
  fi
  echo "Built ${image}:${VERSION}"
}

if [ "${SKIP_BASE:-false}" != "true" ]; then
  build "$BASE" -f base/Dockerfile base
fi
for c in "${capabilities[@]}"; do
  build "${REGISTRY}/ansible-ee-${c}" -f Dockerfile.capability \
    --build-arg "BASE_IMAGE=${BASE}:${VERSION}" --build-arg "CAPABILITY=${c}" .
done
