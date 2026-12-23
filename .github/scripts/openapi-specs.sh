#!/usr/bin/env bash
# Regenerates the api-docs-for-ui.yaml of all backend services with their OpenApiSpecGenerationTest (no running
# services or Docker needed). With --check it then fails if a committed spec differs from the regenerated one, i.e. if
# a REST API was changed without regenerating its spec. Further arguments are passed to Maven.
# Run from the repository root: bash .github/scripts/openapi-specs.sh [--check] [maven args]
set -euo pipefail

CHECK=false
if [[ "${1:-}" == --check ]]; then CHECK=true; shift; fi

# service app module -> package of its OpenApiSpecGenerationTest
declare -A SERVICES=(
  [platform_management/platform_management.service/platform_management.service.app]=org.eclipse.slm.platform_management.service.app
  [resource_management/resource_management.service/resource_management.service.app]=org.eclipse.slm.resource_management.service.app
  [service_management/service_management.service/service_management.service.app]=org.eclipse.slm.service_management.service.app
  [notification_service/notification_service.service/notification_service.service.app]=org.eclipse.slm.notification_service.service.app
  [information_service/information_service.service/information_service.service.app]=org.eclipse.slm.information_service.service.app
)

projects=$(IFS=,; echo "${!SERVICES[*]}")
tests=""
for app in "${!SERVICES[@]}"; do tests+="${tests:+,}${SERVICES[$app]}.OpenApiSpecGenerationTest"; done

# The fully qualified test names keep the other tests of the upstream modules from running
mvn "$@" --projects "$projects" --also-make \
  -Dtest="$tests" -Dsurefire.failIfNoSpecifiedTests=false -DgenerateOpenApiSpec=true test

specs=()
for app in "${!SERVICES[@]}"; do
  specs+=("${app%/*}/$(basename "${app%.app}").client/src/main/resources/api-docs-for-ui.yaml")
done

# info.version is the version of the pom; it is ignored so that a version bump (release) needs no regeneration.
# It is the only "version" key at the indentation of 2 spaces.
strip_version() { sed '/^  version: /d'; }
outdated=()
for spec in "${specs[@]}"; do
  if ! diff -q <(git show "HEAD:$spec" 2>/dev/null | strip_version) <(strip_version < "$spec") > /dev/null; then
    outdated+=("$spec")
  fi
done

if [[ ${#outdated[@]} -eq 0 ]]; then
  echo "All OpenAPI specs are up to date."
  exit 0
fi
specs=("${outdated[@]}")

git diff --stat -- "${specs[@]}"
if [[ "$CHECK" == true ]]; then
  git diff -- "${specs[@]}"
  message="OpenAPI specs are out of date: a REST API changed without regenerating its api-docs-for-ui.yaml. Run 'bash .github/scripts/openapi-specs.sh' and commit the result (see docs/docs/development/openapi-specifications.md)."
  if [[ -n "${GITHUB_ACTIONS:-}" ]]; then echo "::error::$message"; else echo "$message" >&2; fi
  exit 1
fi
echo "Regenerated OpenAPI specs differ from the committed ones, review and commit them."
