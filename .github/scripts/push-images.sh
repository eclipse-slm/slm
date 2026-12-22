#!/usr/bin/env bash
# Pushes the images of this repository that were built locally with the tag <version>, under each of the given tags
# (created if missing). ghcr.io sporadically answers "unknown blob" for layers that were just pushed, and
# docker-maven-plugin does not retry a push, so the images are pushed here, each with several attempts.
# Usage: push-images.sh <version> <tag>...   (RETRY_WAIT: seconds to wait, multiplied by the number of the attempt)
set -euo pipefail

version=$1
shift
[ $# -gt 0 ] || { echo "No tag given" >&2; exit 2; }

push() {
  local attempt
  for attempt in 1 2 3 4 5; do
    if docker push "$1"; then
      echo "Pushed $1"
      return 0
    fi
    echo "Push of $1 failed (attempt $attempt)"
    [ "$attempt" -eq 5 ] || sleep $((attempt * ${RETRY_WAIT:-10}))
  done
  echo "::error::Push of $1 failed" >&2
  return 1
}
export -f push

images=$(docker images --format '{{.Repository}}:{{.Tag}}' | grep -E "^ghcr\.io/eclipse-slm/.*:${version//./\\.}$" | sort -u || true)
[ -n "$images" ] || { echo "No local images with tag $version found" >&2; exit 1; }

# one tag after the other: the second tag of an image then only needs its manifest
for tag in "$@"; do
  while IFS= read -r image; do
    [ "$tag" = "$version" ] || docker tag "$image" "${image%:*}:$tag"
  done <<<"$images"
  echo "Pushing $(wc -l <<<"$images") images as :$tag"
  sed "s|:${version//./\\.}\$|:$tag|" <<<"$images" | xargs -P 6 -I{} bash -c 'push "$1"' _ {}
done
