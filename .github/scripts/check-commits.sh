#!/usr/bin/env bash
# Checks that commit messages follow Conventional Commits (see CONTRIBUTING.md).
#
#   check-commits.sh <range>        every non-merge commit of a git range, e.g. origin/main..HEAD
#   check-commits.sh --title "..."  a single message, e.g. a pull request title
set -euo pipefail

pattern='^(feat|fix|perf|refactor|docs|test|style|build|ci|chore|revert)(\([a-z0-9-]+\))?!?: [^ ]'
failed=0

check() { # <label> <message>
  local problem=""
  if ! [[ $2 =~ $pattern ]]; then problem="expected <type>(<scope>): <description>"
  elif (( ${#2} > 72 )); then problem="first line is ${#2} characters long, the limit is 72"
  elif [[ $2 == *. ]]; then problem="remove the final period"
  fi
  if [[ -n $problem ]]; then
    echo "✗ $1 $2"
    echo "    $problem"
    failed=1
  else
    echo "✓ $1 $2"
  fi
}

if [[ ${1:-} == --title ]]; then
  check "title" "${2:-}"
else
  while read -r sha subject; do
    check "$sha" "$subject"
  done < <(git log --no-merges --reverse --format='%h %s' "${1:?missing range}")
fi

if (( failed )); then
  echo
  echo "See the commit message rules in CONTRIBUTING.md."
fi
exit "$failed"
