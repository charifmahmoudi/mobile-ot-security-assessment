#!/usr/bin/env bash
# Exercise the real filters and fail on any unexpected GitHub operation.
set -euo pipefail
export GITHUB_REPOSITORY=example/atlas
gh() {
  local base="https://github.com/$GITHUB_REPOSITORY"
  case "$1 $2" in
    'project item-list')
      [[ $3 == 6 ]] || return 1
      jq -r "${!#}" <<< '{"items":[{"content":{"url":"https://github.com/example/atlas/issues/6"},"status":"In Progress"},{"content":{"url":"https://github.com/example/atlas/issues/65"},"status":"Done"},{"content":{}}]}'
      if [[ $scenario == repeat ]]; then echo "$base/issues/7"; fi
      ;;
    'api --paginate')
      [[ $3 == "repos/$GITHUB_REPOSITORY/issues?state=open&per_page=100" ]] || return 1
      jq -r "${!#}" <<< '[{"html_url":"https://github.com/example/atlas/issues/6"},{"pull_request":{},"html_url":"https://github.com/example/atlas/pull/67"}]'
      jq -r "${!#}" <<< '[{"html_url":"https://github.com/example/atlas/issues/7"}]'
      if [[ $scenario == failure ]]; then return 42; fi
      ;;
    'project item-add')
      echo "add ${!#} to $3" >&2
      ;;
    *) echo "Unexpected command: $*" >&2; return 1 ;;
  esac
}
export -f gh
run() { scenario="$1" bash tools/sync_github_planning.sh project 2>&1; }
first=$(run first)
[[ $first == $'add https://github.com/example/atlas/issues/7 to 6\nAdded 1 missing issues to project 6.' ]]
second=$(run repeat)
[[ $second == 'Added 0 missing issues to project 6.' ]]
if output=$(run failure); then
  echo "A failed API page must stop the import" >&2
  exit 1
fi
[[ -z $output ]]
echo "Planning import: PASS"
