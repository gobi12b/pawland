#!/usr/bin/env bash
# Fail if commit messages (or the PR body) contain AI session metadata.
# Usage: check-session-metadata.sh [<rev-list args>]
#   default: PR -> commits not in the base branch; push -> commits since the
#   previous tip; otherwise the last commit only.
# Env: PR_BODY (PR description), GITHUB_BASE_REF, BEFORE (push 'before' sha).
set -euo pipefail

pattern='^Claude-Session:|claude\.ai/code/session_[0-9A-Za-z]|session_[0-9A-Za-z]{16,}'
fail=0

if [[ $# -gt 0 ]]; then
  range=("$@")
elif [[ -n ${GITHUB_BASE_REF:-} ]]; then
  range=("origin/$GITHUB_BASE_REF..HEAD")
elif [[ -n ${BEFORE:-} && ! ${BEFORE} =~ ^0+$ ]] && git cat-file -e "$BEFORE^{commit}" 2>/dev/null; then
  range=("$BEFORE..HEAD")
else
  range=(--max-count=1 HEAD)
fi

while IFS= read -r sha; do
  if git log -1 --format=%B "$sha" | grep -qiE "$pattern"; then
    echo "::error title=Session metadata::Commit $sha contains AI session metadata. Remove it (git rebase -i / filter-repo) and force-push."
    fail=1
  fi
done < <(git rev-list "${range[@]}")

if [[ -n ${PR_BODY:-} ]] && grep -qiE "$pattern" <<<"$PR_BODY"; then
  echo "::error title=Session metadata::PR description contains AI session metadata. Edit the PR body."
  fail=1
fi

[[ $fail -eq 0 ]] && echo "No session metadata found in ${range[*]}."
exit $fail
