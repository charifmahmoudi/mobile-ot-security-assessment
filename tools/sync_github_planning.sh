#!/usr/bin/env bash
set -euo pipefail
mode="${1:?mode required}"
repo="${GITHUB_REPOSITORY:-charifmahmoudi/mobile-ot-security-assessment}"
label() { gh api --method POST "repos/${repo}/labels" -f name="$1" -f color="$2" -f description="$3" >/dev/null 2>&1 || true; }
milestone() { gh api --method POST "repos/${repo}/milestones" -f title="$1" -f description="$2" >/dev/null 2>&1 || true; }
case "$mode" in
labels-milestones)
  label 'execution: human' 5319E7 'Human product, architecture, field or adoption work'
  label 'execution: agent' 1D76DB 'Scoped coding-agent implementation'
  label 'execution: human+agent' C5DEF5 'Agent implementation with human validation'
  label 'state: needs-product-decision' D4C5F9 'Blocked on product/adopter decision'
  label 'state: needs-architecture' BFDADC 'Blocked on architecture contract'
  label 'state: ready-for-agent' 0E8A16 'Contract complete for agent assignment'
  label 'state: needs-human-validation' FBCA04 'Implementation exists; human evidence required'
  label 'state: blocked-by-evidence' D93F0B 'Cannot proceed without external evidence'
  label 'area: governance' 7057FF 'Open-source governance and adoption'
  label 'area: capability' 5319E7 'Installable capability ecosystem'
  label 'area: protocol' 1D76DB 'Industrial protocol analysis'
  label 'area: ml' C2E0C6 'Machine learning and model governance'
  label 'area: ui' F9D0C4 'User experience and visualization'
  label 'area: topology' F9D0C4 'Topology and physical visibility'
  label 'area: appliance' D93F0B 'Hardware and field appliance'
  milestone 'A0 — Externally reproducible' 'Clean-environment installation and deterministic sample'
  milestone 'A1 — Practically useful' 'Independent practitioner completes a useful assessment'
  milestone 'A2 — Repeatably adoptable' 'Multiple practitioners repeat the workflow'
  milestone 'A3 — Community extensible' 'External contributors reproduce and extend Atlas'
  ;;
project)
  owner_login='charifmahmoudi'
  project_number=6
  # Read both lists before writing. A failed page must not look like an empty list.
  existing=$(gh project item-list "$project_number" --owner "$owner_login" --limit 10000 \
    --format json --jq '.items[] | .content.url // empty')
  issues=$(gh api --paginate "repos/$repo/issues?state=open&per_page=100" \
    --jq '.[] | select(.pull_request == null) | .html_url')

  added=0
  while IFS= read -r url; do
    [ -n "$url" ] || continue
    if grep -Fxq -- "$url" <<< "$existing"; then
      continue
    fi
    gh project item-add "$project_number" --owner "$owner_login" --url "$url" >/dev/null
    added=$((added + 1))
  done <<< "$issues"
  echo "Added $added missing issues to project $project_number."
  ;;
*) echo "unknown mode: $mode" >&2; exit 2 ;;
esac
