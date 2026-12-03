#!/usr/bin/env bash
# Enforce Conventional Commits (https://www.conventionalcommits.org/) headers:
#   <type>(<optional scope>)<optional !>: <description>
# Usage:
#   check-conventional-commits.sh --file <msg-file>   # lint one message (commit-msg hook)
#   check-conventional-commits.sh [<rev-list args>]   # lint a range of commits (CI)
#   default range: PR -> commits not in the base branch; push -> commits since the
#   previous tip; otherwise the last commit only.
# Env: GITHUB_BASE_REF, BEFORE (push 'before' sha).
# Merge commits are skipped. Commits up to and including $SINCE (when the rule was
# introduced) are exempt.
set -euo pipefail

TYPES='feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert'
HEADER_RE="^(${TYPES})(\([a-z0-9._/-]+\))?!?: [^ ](.*[^.])?$"
MAX_HEADER=72
SINCE=${CC_SINCE-3353eea} # last commit before Conventional Commits were enforced

# lint_header <header> -> prints a reason and returns 1 when invalid
lint_header() {
  local h=$1
  # git's own auto-generated headers are fine
  [[ $h =~ ^(Merge|Revert\ \") ]] && return 0
  if [[ ! $h =~ $HEADER_RE ]]; then
    echo "header must be '<type>(<scope>)!: <description>' with type one of: ${TYPES//|/, };"
    echo "  lower-case scope, a space after ':', and no trailing period"
    return 1
  fi
  if (( ${#h} > MAX_HEADER )); then
    echo "header is ${#h} chars; keep it to $MAX_HEADER or fewer"
    return 1
  fi
}

# lint_body <full message> -> second line must be blank when there is a body
lint_body() {
  local second
  second=$(sed -n 2p <<<"$1")
  if [[ -n $second ]]; then
    echo "leave a blank line between the header and the body"
    return 1
  fi
}

lint_message() {
  local msg header
  msg=$(grep -v '^#' <<<"$1" | sed -e '/./,$!d') # drop comments + leading blanks
  header=$(head -n1 <<<"$msg")
  lint_header "$header" && lint_body "$msg"
}

if [[ ${1:-} == --file ]]; then
  msg=$(cat "$2")
  header=$(grep -v '^#' <<<"$msg" | sed -e '/./,$!d' | head -n1)
  # allow `git commit --fixup/--squash` locally; CI rejects them on push
  [[ $header =~ ^(fixup|squash|amend)!\  ]] && exit 0
  if ! reason=$(lint_message "$msg"); then
    echo "✖ Not a Conventional Commit: \"$header\"" >&2
    echo "  $reason" >&2
    echo "  e.g. 'feat(pets): add colour picker' or 'fix: keep trail when turning back'" >&2
    exit 1
  fi
  exit 0
fi

if [[ $# -gt 0 ]]; then
  range=("$@")
elif [[ -n ${GITHUB_BASE_REF:-} ]]; then
  range=("origin/$GITHUB_BASE_REF..HEAD")
elif [[ -n ${BEFORE:-} && ! ${BEFORE} =~ ^0+$ ]] && git cat-file -e "$BEFORE^{commit}" 2>/dev/null; then
  range=("$BEFORE..HEAD")
else
  range=(--max-count=1 HEAD)
fi
exempt=()
git cat-file -e "$SINCE^{commit}" 2>/dev/null && exempt=("^$SINCE")

fail=0 n=0
while IFS= read -r sha; do
  n=$((n + 1))
  msg=$(git log -1 --format=%B "$sha")
  if ! reason=$(lint_message "$msg"); then
    echo "::error title=Conventional Commits::Commit ${sha:0:7} \"$(head -n1 <<<"$msg")\": ${reason//$'\n'/ }"
    fail=1
  fi
done < <(git rev-list --no-merges "${range[@]}" "${exempt[@]}")

[[ $fail -eq 0 ]] && echo "All $n commit(s) in ${range[*]} follow Conventional Commits."
exit $fail
