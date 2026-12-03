#!/usr/bin/env bash
# Publish the signed APK from the `sign` job (in ./dist) as the GitHub Release
# of $TAG (vX.Y.Z): APK + SHA-256 + R8 mapping, auto-generated notes.
#
# The release is created as a draft, every asset is (re)uploaded, and only then
# is it published, so a published release is complete and, with immutable
# releases on, final. A published release is never modified. Re-running
# finishes a leftover draft: its assets are replaced, so no stale bytes from an
# earlier attempt survive. Retries transient API failures. Needs GH_TOKEN with
# contents:write.
set -euo pipefail

: "${GITHUB_REPOSITORY:?}" "${TAG:?}" "${LABEL:?}" "${VERSION_NAME:?}" "${VERSION_CODE:?}"
export GH_REPO=$GITHUB_REPOSITORY
RUN_URL="$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"
[[ $TAG =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "::error::Not a release tag: $TAG"; exit 1; }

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
files=("pawland-$LABEL.apk" "pawland-$LABEL.apk.sha256" "pawland-$LABEL-mapping.txt")
sha256sum -c "pawland-$LABEL.apk.sha256"

notes="Pawland $VERSION_NAME (versionCode $VERSION_CODE). Install \`pawland-$TAG.apk\` on Android (allow installs from unknown sources); verify it with the \`.sha256\` file, its signing certificate (SHA-256 $(tr -d '\n' < "$GITHUB_WORKSPACE/config/release-cert.sha256")) or \`gh attestation verify pawland-$TAG.apk -R $GITHUB_REPOSITORY\`. Built by $RUN_URL."
create_draft() {
  release_exists "$TAG" || gh release create "$TAG" --draft --verify-tag \
    --title "Pawland $TAG" --generate-notes --notes "$notes"
}

if release_exists "$TAG" && [[ $(gh release view "$TAG" --json isDraft -q .isDraft) != true ]]; then
  echo "::error title=Release exists::$TAG is already published; published releases are never modified. Merge a fix to release the next version."
  exit 1
fi
retry create_draft
retry gh release upload "$TAG" "${files[@]}" --clobber # only ever a draft here
retry gh release edit "$TAG" --draft=false
echo "### Published release [$TAG]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/releases/tag/$TAG)" >> "$GITHUB_STEP_SUMMARY"
