#!/usr/bin/env bash
# Publish the APK built by the `build` job (in ./dist) as a GitHub release.
#
#   refs/heads/main      -> rolling pre-release "rolling" (tag force-moved to
#                           this commit, assets replaced; stable download URL:
#                           releases/download/rolling/pawland-main.apk)
#   refs/tags/vX.Y.Z     -> versioned release with auto-generated notes,
#                           APK + SHA-256 + R8 mapping
#
# Idempotent (safe to re-run) and retries transient API failures (e.g. the
# one-off "HTTP 403: Resource not accessible by integration" seen in run
# 46934605661). Needs GH_TOKEN with contents:write.
set -euo pipefail

: "${GITHUB_REPOSITORY:?}" "${GITHUB_SHA:?}" "${GITHUB_REF:?}" "${LABEL:?}" "${VERSION_NAME:?}" "${VERSION_CODE:?}"
export GH_REPO=$GITHUB_REPOSITORY
RUN_URL="$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"
ROLLING_TAG=rolling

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

if [[ $GITHUB_REF != refs/heads/main ]]; then
  echo "Nothing to publish for $GITHUB_REF"; exit 0
fi

# ---- rolling pre-release from main ------------------------------------------
cp "pawland-$LABEL.apk" pawland-main.apk
sha256sum pawland-main.apk > pawland-main.apk.sha256
cp "pawland-$LABEL-mapping.txt" pawland-main-mapping.txt

# Point the rolling tag at this commit (create or force-move).
move_tag() {
  gh api -X PATCH "repos/$GITHUB_REPOSITORY/git/refs/tags/$ROLLING_TAG" -f sha="$GITHUB_SHA" -F force=true >/dev/null 2>&1 ||
    gh api -X POST "repos/$GITHUB_REPOSITORY/git/refs" -f ref="refs/tags/$ROLLING_TAG" -f sha="$GITHUB_SHA" >/dev/null
}
retry move_tag

notes="Rolling build of \`main\` — always the newest commit, may be unstable. For stable builds use the versioned (vX.Y.Z) releases.

- Commit: $GITHUB_SERVER_URL/$GITHUB_REPOSITORY/commit/$GITHUB_SHA
- Version: \`$VERSION_NAME\` (versionCode $VERSION_CODE)
- Workflow run: $RUN_URL
- Updated: $(date -u '+%Y-%m-%d %H:%M UTC')

Install \`pawland-main.apk\` on Android (allow installs from unknown sources)."
files=(pawland-main.apk pawland-main.apk.sha256 pawland-main-mapping.txt)

if release_exists "$ROLLING_TAG"; then
  retry gh release edit "$ROLLING_TAG" --title "Pawland rolling build (main) — $VERSION_NAME" \
    --notes "$notes" --prerelease --latest=false
  retry gh release upload "$ROLLING_TAG" "${files[@]}" --clobber
else
  retry gh release create "$ROLLING_TAG" "${files[@]}" --verify-tag --prerelease --latest=false \
    --title "Pawland rolling build (main) — $VERSION_NAME" --notes "$notes"
fi
echo "### Updated rolling pre-release [$ROLLING_TAG]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/releases/tag/$ROLLING_TAG) → \`$VERSION_NAME\`" >> "$GITHUB_STEP_SUMMARY"
