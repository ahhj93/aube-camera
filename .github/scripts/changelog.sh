#!/usr/bin/env bash
# Prints what CHANGELOG.md says about a version. Fails if it says nothing.
#
#   changelog.sh 1.2.1
set -euo pipefail

file="$(dirname "$0")/../../CHANGELOG.md"
notes=$(awk -v version="${1:?missing version}" '/^## /{ found = ($2 == version); next } found' "$file")
if [[ -z ${notes//[[:space:]]/} ]]; then
  echo "::error::CHANGELOG.md has no section \"## $1\". Describe the version there first." >&2
  exit 1
fi
# The command substitution already removed the blank lines at the end; this removes those at the start.
printf '%s\n' "$notes" | sed '/./,$!d'
