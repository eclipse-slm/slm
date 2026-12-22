#!/usr/bin/env bash
# Runs Maven with the given arguments and repeats it, without tests, if nothing but pushes of images failed: ghcr.io
# rejects single pushes now and then ("unknown blob"), and docker-maven-plugin does not retry them. Any other failure
# ends the build at once. For snapshot builds only: a repeated release deployment could publish artifacts twice.
# Usage: mvn-retry-image-push.sh <maven arguments>   (MVN: other Maven command, RETRY_WAIT: seconds before a retry)
set -uo pipefail

ATTEMPTS=3
log=$(mktemp)
trap 'rm -f "$log"' EXIT
extra=()

for attempt in $(seq 1 "$ATTEMPTS"); do
  "${MVN:-mvn}" "$@" ${extra[@]+"${extra[@]}"} 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  [ "$status" -eq 0 ] && exit 0

  failed=$(grep -F '[ERROR] Failed to execute goal' "$log" || true)
  other=$(grep -vE 'docker-maven-plugin:[^ ]+:push .*Unable to push' <<<"$failed" || true)
  if [ -z "$failed" ] || [ -n "$other" ] || [ "$attempt" -eq "$ATTEMPTS" ]; then
    exit "$status"
  fi
  echo "::warning::Only pushes of images failed (attempt $attempt of $ATTEMPTS), running Maven again without tests"
  # the tests have passed in the first run
  extra=(-DskipTests)
  sleep "${RETRY_WAIT:-$((attempt * 30))}"
done
