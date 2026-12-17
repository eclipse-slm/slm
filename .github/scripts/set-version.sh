#!/usr/bin/env bash
# Sets the SLM version (<revision> of the root pom) everywhere it is named: pom, UI image, the committed OpenAPI specs
# of the services (the openapi-specs check compares their version) and the installation docs. See RELEASE.md.
#
# Usage: .github/scripts/set-version.sh <X.Y.Z | X.Y.Z-rc.N | X.Y.Z-SNAPSHOT>
set -euo pipefail

NEW_VERSION="${1:-}"
if [[ ! "$NEW_VERSION" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-SNAPSHOT|-rc\.[1-9][0-9]*)?$ ]]; then
  echo "Usage: $0 <X.Y.Z | X.Y.Z-rc.N | X.Y.Z-SNAPSHOT>" >&2
  exit 1
fi

cd "$(dirname "$0")/../.."
OLD_VERSION=$(grep -oPm1 '(?<=<revision>)[^<]+' pom.xml)
[[ "$OLD_VERSION" == "$NEW_VERSION" ]] && { echo "Version is already $NEW_VERSION"; exit 0; }

# RELEASE.md and the tests use versions as examples
EXCLUDES=(':!RELEASE.md' ':!ui/vite/tests' ':!.github')
git grep -lF -- "$OLD_VERSION" -- "${EXCLUDES[@]}" | while IFS= read -r file; do
  sed -i "s/$(printf '%s' "$OLD_VERSION" | sed 's/[.]/\\./g')/$NEW_VERSION/g" "$file"
  echo "  $file"
done

LEFT=$(git grep -nF -- "$OLD_VERSION" -- "${EXCLUDES[@]}" || true)
if [[ -n "$LEFT" ]]; then
  echo "Old version $OLD_VERSION is still named in:" >&2
  echo "$LEFT" >&2
  exit 1
fi
echo "SLM version $OLD_VERSION -> $NEW_VERSION"
