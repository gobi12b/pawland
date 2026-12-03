#!/usr/bin/env bash
# Publish the APK built by the `build` job (in ./dist) as a GitHub release.
#
#   refs/tags/vX.Y.Z[-pre] -> versioned release with auto-generated notes,
#                             APK + SHA-256 + R8 mapping (anything else: no-op)
#
# Idempotent (safe to re-run) and retries transient API failures (e.g. the
# one-off "HTTP 403: Resource not accessible by integration" seen in run
# 46934605661). Needs GH_TOKEN with contents:write.
set -euo pipefail

: "${GITHUB_REPOSITORY:?}" "${GITHUB_SHA:?}" "${GITHUB_REF:?}" "${LABEL:?}" "${VERSION_NAME:?}" "${VERSION_CODE:?}"
export GH_REPO=$GITHUB_REPOSITORY
RUN_URL="$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"

retry() {
  local n=1 max=5 delay=5
  until "$@"; do
    if (( n >= max )); then echo "::error::Failed after $n attempts: $*"; return 1; fi
    echo "::warning::Attempt $n failed: $* (retrying in ${delay}s)"
    sleep "$delay"; n=$((n + 1)); delay=$((delay * 2))
  done
}

release_exists() { gh release view "$1" --json tagName >/dev/null 2>&1; }

cd dist
ls -la

if [[ $GITHUB_REF == refs/tags/v* ]]; then
  tag=$GITHUB_REF_NAME
  files=("pawland-$LABEL.apk" "pawland-$LABEL.apk.sha256" "pawland-$LABEL-mapping.txt")
  prerelease=()
  [[ $tag == *-* ]] && prerelease=(--prerelease)
  if release_exists "$tag"; then
    retry gh release upload "$tag" "${files[@]}" --clobber
  else
    retry gh release create "$tag" "${files[@]}" --verify-tag "${prerelease[@]}" \
      --title "Pawland $tag" --generate-notes \
      --notes "Pawland $VERSION_NAME (versionCode $VERSION_CODE). Install \`pawland-$tag.apk\` on Android (allow installs from unknown sources); verify it with the \`.sha256\` file. Built by $RUN_URL."
  fi
  echo "### Published release [$tag]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/releases/tag/$tag)" >> "$GITHUB_STEP_SUMMARY"
  exit 0
fi

echo "Nothing to publish for $GITHUB_REF"
