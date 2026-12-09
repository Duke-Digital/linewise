#!/usr/bin/env bash
# Prints the release notes for one version: the section of CHANGELOG.md under "## <version>", up to the next "## ".
# Fails when there is no such section or it is empty, so a release is never published without notes.
#
#   tools/release/notes.sh 0.8.0
set -euo pipefail
version="${1:?usage: notes.sh <version>}"
changelog="$(dirname "$0")/../../CHANGELOG.md"
notes="$(awk -v v="$version" '
  /^## / { if (found) exit; found = ($2 == v) ; next }
  found { print }
' "$changelog" | sed -e '/./,$!d' | sed -e ':a' -e '/^\n*$/{$d;N;ba' -e '}')"
if [[ -z "${notes//[[:space:]]/}" ]]; then
  echo "CHANGELOG.md has no notes under \"## $version\"" >&2
  exit 1
fi
printf '%s\n' "$notes"
