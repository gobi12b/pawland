#!/usr/bin/env bash
# Next semantic version for HEAD, from the Conventional Commits since the last
# stable tag (vX.Y.Z, pre-release tags like v0.7.1-beta are ignored as a base).
#
#   scripts/ci/next-version.sh [<rev>]     # prints e.g. "v0.8.0", or nothing when
#                                          # <rev> (default HEAD) is already tagged
#
# Bump rules (merge commits are ignored; with squash merges the PR title counts):
#   BREAKING CHANGE: footer or "type!:"  -> major   (minor while still 0.x)
#   feat                                 -> minor
#   anything else (fix, perf, docs, ...)  -> patch   (every merge to main releases)
# Env: VERBOSE=1 prints the reasoning to stderr.
set -euo pipefail

rev=${1:-HEAD}
log() { [[ -n ${VERBOSE:-} ]] && echo "$*" >&2 || true; }

if tag=$(git tag --points-at "$rev" --list 'v[0-9]*.[0-9]*.[0-9]*' | grep -v -- - | head -1) && [[ -n $tag ]]; then
  log "$rev is already tagged $tag"
  exit 0
fi

last=$(git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' --exclude 'v*-*' "$rev" 2>/dev/null || true)
range=("$rev")
[[ -n $last ]] && range=("$last..$rev")
IFS=. read -r major minor patch <<<"${last#v}"
major=${major:-0} minor=${minor:-0} patch=${patch:-0}

bump=0 # 1 patch, 2 minor, 3 major
while IFS= read -r -d '' msg; do
  msg=${msg#"${msg%%[![:space:]]*}"} # records after the first start with a newline
  [[ -z $msg ]] && continue
  subject=${msg%%$'\n'*}
  if [[ $subject =~ ^[a-z]+(\([^\)]*\))?!: ]] || grep -qE '^BREAKING[ -]CHANGE:' <<<"$msg"; then
    b=3
  elif [[ $subject =~ ^feat(\([^\)]*\))?: ]]; then
    b=2
  else
    b=1
  fi
  log "  [$b] $subject"
  (( b > bump )) && bump=$b
done < <(git log --no-merges --format='%B%x00' "${range[@]}")

if (( bump == 0 )); then
  log "no commits since ${last:-the beginning}"
  exit 0
fi
case $bump in
  3) if (( major == 0 )); then minor=$((minor + 1)); patch=0; else major=$((major + 1)); minor=0; patch=0; fi ;;
  2) minor=$((minor + 1)); patch=0 ;;
  1) patch=$((patch + 1)) ;;
esac
log "last stable tag ${last:-<none>}, bump $(sed -n "${bump}p" <<<$'patch\nminor\nmajor')"
echo "v$major.$minor.$patch"
