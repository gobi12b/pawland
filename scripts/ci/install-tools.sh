#!/usr/bin/env bash
# Download pinned, checksum-verified CI tools into a directory (default:
# ~/.cache/pawland-ci-tools). Works locally and in CI (where the directory is
# cached with actions/cache keyed on this file's hash).
#
#   scripts/ci/install-tools.sh [ktlint] [detekt] [gitleaks]   (default: all)
#
# To bump a tool: change the version AND its sha256 below.
set -euo pipefail

TOOLS_DIR="${TOOLS_DIR:-$HOME/.cache/pawland-ci-tools}"
mkdir -p "$TOOLS_DIR"

KTLINT_VERSION=1.8.0
KTLINT_SHA256=a3fd620207d5c40da6ca789b95e7f823c54e854b7fade7f613e91096a3706d75
DETEKT_VERSION=1.23.8
DETEKT_SHA256=2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1
GITLEAKS_VERSION=8.30.1
GITLEAKS_SHA256=551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb

fetch() { # url dest sha256
  local url=$1 dest=$2 sum=$3
  if [[ -f $dest ]] && echo "$sum  $dest" | sha256sum -c --quiet - 2>/dev/null; then
    return 0
  fi
  curl -fsSL --retry 3 -o "$dest.tmp" "$url"
  echo "$sum  $dest.tmp" | sha256sum -c --quiet -
  mv "$dest.tmp" "$dest"
}

want=("$@")
[[ ${#want[@]} -eq 0 ]] && want=(ktlint detekt gitleaks)

for tool in "${want[@]}"; do
  case $tool in
    ktlint)
      fetch "https://github.com/pinterest/ktlint/releases/download/$KTLINT_VERSION/ktlint" \
        "$TOOLS_DIR/ktlint-$KTLINT_VERSION" "$KTLINT_SHA256"
      chmod +x "$TOOLS_DIR/ktlint-$KTLINT_VERSION"
      ln -sf "ktlint-$KTLINT_VERSION" "$TOOLS_DIR/ktlint"
      ;;
    detekt)
      fetch "https://github.com/detekt/detekt/releases/download/v$DETEKT_VERSION/detekt-cli-$DETEKT_VERSION-all.jar" \
        "$TOOLS_DIR/detekt-cli-$DETEKT_VERSION.jar" "$DETEKT_SHA256"
      ln -sf "detekt-cli-$DETEKT_VERSION.jar" "$TOOLS_DIR/detekt-cli.jar"
      ;;
    gitleaks)
      tgz="$TOOLS_DIR/gitleaks-$GITLEAKS_VERSION.tar.gz"
      fetch "https://github.com/gitleaks/gitleaks/releases/download/v$GITLEAKS_VERSION/gitleaks_${GITLEAKS_VERSION}_linux_x64.tar.gz" \
        "$tgz" "$GITLEAKS_SHA256"
      tar -xzf "$tgz" -C "$TOOLS_DIR" gitleaks
      ;;
    *) echo "unknown tool: $tool" >&2; exit 2 ;;
  esac
done

echo "$TOOLS_DIR"
