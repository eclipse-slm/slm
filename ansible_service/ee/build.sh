#!/usr/bin/env bash
# Builds (and optionally pushes) the SLM ansible_service Execution Environments kept in this repository: the base image
# `ansible-ee-base` (also the default image of jobs) and one image `ansible-ee-<name>` per directory in capabilities/
# (currently the profilers). Capability images are built by the capability repositories themselves (see README.md).
# CI-agnostic: only needs docker.
#
#   ./build.sh                      base + all images of capabilities/
#   ./build.sh pr-webcams           base + the selected images (directory names in capabilities/)
#
# The base image has its own version, independent of the SLM version: base/VERSION. A published base version is
# immutable: if <registry>/ansible-ee-base:<base version> already exists, it is not pushed again (a change of base/
# requires bumping base/VERSION). Moving tags (EXTRA_TAGS, BASE_EXTRA_TAGS) are always pushed.
#
#   ANSIBLE_EE_BASE_VERSION  tag of the base image (default: content of base/VERSION); the profiler images are built
#                            FROM <registry>/ansible-ee-base:<base version>
#   ANSIBLE_EE_VERSION  tag of the profiler images; equals the SLM version (default: SLM_VERSION, else `latest`)
#   ANSIBLE_EE_REGISTRY repository namespace (default: ghcr.io/eclipse-slm)
#   PUSH=true           push after the build (docker login to the registry first); otherwise a dry run that only
#                       logs what would be pushed
#   EXTRA_TAGS          space separated additional tags for every image, e.g. "develop" or "latest"
#   BASE_EXTRA_TAGS     space separated additional tags for the base image only, e.g. a branch tag
#   PUSH_BASE_VERSION=false  never push the base image with its version tag (e.g. branch deploys)
#   SKIP_BASE=true      do not rebuild the base image (it must exist locally or in the registry for its version)
set -euo pipefail
cd "$(dirname "$0")"

REGISTRY="${ANSIBLE_EE_REGISTRY:-ghcr.io/eclipse-slm}"
VERSION="${ANSIBLE_EE_VERSION:-${SLM_VERSION:-latest}}"
BASE_VERSION="${ANSIBLE_EE_BASE_VERSION:-$(tr -d '[:space:]' < base/VERSION)}"
BASE="${REGISTRY}/ansible-ee-base"
PUSH="${PUSH:-false}"
[ -n "$BASE_VERSION" ] || { echo "No base version (base/VERSION is empty)" >&2; exit 1; }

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
  if [ "$PUSH" != "true" ]; then echo "[dry run] would push $1"; return 0; fi
  local attempt
  for attempt in 1 2 3; do
    docker push "$1" && return 0
    [ "$attempt" -lt 3 ] || { echo "Push of $1 failed" >&2; return 1; }
    echo "Push of $1 failed (attempt $attempt), retrying"; sleep $((attempt * 10))
  done
}

remote_exists() { # <image:tag>; 0 = exists, 1 = does not exist, 2 = unknown (registry not reachable, no access, ...)
  local out
  if out=$(docker manifest inspect "$1" 2>&1); then return 0; fi
  if grep -qiE 'no such manifest|manifest unknown' <<<"$out"; then return 1; fi
  echo "Cannot check whether $1 exists: $out" >&2
  return 2
}

build() { # <image> <tag> <space separated extra tags> <extra docker build args...>
  local image="$1" tag="$2" extra="$3"; shift 3
  local tags=(-t "${image}:${tag}")
  for t in $extra; do tags+=(-t "${image}:${t}"); done
  docker build "${tags[@]}" "$@"
  echo "Built ${image}:${tag} ${extra}"
}

push_base() {
  local rc=0
  if [ "${PUSH_BASE_VERSION:-true}" != "true" ]; then
    echo "Not pushing ${BASE}:${BASE_VERSION} (PUSH_BASE_VERSION=${PUSH_BASE_VERSION})"
  else
    remote_exists "${BASE}:${BASE_VERSION}" || rc=$?
    case "$rc" in
      0) echo "${BASE}:${BASE_VERSION} already exists and is immutable: not pushing it again." \
              "If base/ changed, bump ansible_service/ee/base/VERSION." ;;
      1) push "${BASE}:${BASE_VERSION}" ;;
      *) if [ "$PUSH" = "true" ]; then
           echo "Refusing to push ${BASE}:${BASE_VERSION} without knowing whether it already exists" >&2; return 1
         fi
         push "${BASE}:${BASE_VERSION}" ;;
    esac
  fi
  for t in ${EXTRA_TAGS:-} ${BASE_EXTRA_TAGS:-}; do push "${BASE}:${t}"; done
}

if [ "${SKIP_BASE:-false}" != "true" ]; then
  build "$BASE" "$BASE_VERSION" "${EXTRA_TAGS:-} ${BASE_EXTRA_TAGS:-}" -f base/Dockerfile base
  push_base
fi
for c in "${capabilities[@]}"; do
  image="${REGISTRY}/ansible-ee-${c}"
  build "$image" "$VERSION" "${EXTRA_TAGS:-}" -f Dockerfile.capability \
    --build-arg "BASE_IMAGE=${BASE}:${BASE_VERSION}" --build-arg "CAPABILITY=${c}" .
  push "${image}:${VERSION}"
  for t in ${EXTRA_TAGS:-}; do push "${image}:${t}"; done
done
