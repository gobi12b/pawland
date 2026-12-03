#!/usr/bin/env bash
# Re-sign a release APK with the real release key and prove it.
#
#   sign-release.sh dist/pawland-vX.Y.Z.apk
#
# Env (from the `release` environment's secrets): KEYSTORE_B64, STORE_PW,
# KEY_ALIAS, KEY_PW. Fails closed: a missing secret, a second signer or a
# certificate other than the one pinned in config/release-cert.sha256 stops
# the release (an APK signed with any other key would not install as an update).
# Rewrites the APK in place and regenerates its .sha256 file.
set -euo pipefail

apk=${1:?usage: sign-release.sh <apk>}
[[ -f $apk ]] || { echo "::error::APK not found: $apk"; exit 1; }

missing=()
for v in KEYSTORE_B64 STORE_PW KEY_ALIAS KEY_PW; do [[ -n ${!v:-} ]] || missing+=("$v"); done
if (( ${#missing[@]} )); then
  echo "::error title=Signing key missing::Secrets not available: ${missing[*]}. They must be set on the 'release' environment."
  exit 1
fi

expected=$(tr -d ' \n' < "$(dirname "$0")/../../config/release-cert.sha256" | tr 'A-F' 'a-f')
[[ $expected =~ ^[0-9a-f]{64}$ ]] || { echo "::error::config/release-cert.sha256 is not a SHA-256 hex digest"; exit 1; }

BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
base64 -d <<<"$KEYSTORE_B64" > "$work/release.keystore"

"$BT/zipalign" -P 16 -f 4 "$apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks "$work/release.keystore" --ks-pass env:STORE_PW \
  --ks-key-alias "$KEY_ALIAS" --key-pass env:KEY_PW \
  --out "$work/signed.apk" "$work/aligned.apk"
rm -f "$work/release.keystore"

certs=$("$BT/apksigner" verify --print-certs "$work/signed.apk" 2>/dev/null)
signers=$(grep -c '^Signer #[0-9]* certificate SHA-256 digest:' <<<"$certs" || true)
got=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<<"$certs")
if [[ $signers -ne 1 || $got != "$expected" ]]; then
  echo "::error title=Wrong signer::APK signed by '$got' ($signers signer(s)); expected exactly $expected (config/release-cert.sha256)."
  exit 1
fi

mv "$work/signed.apk" "$apk"
(cd "$(dirname "$apk")" && sha256sum "$(basename "$apk")" > "$(basename "$apk").sha256" && cat "$(basename "$apk").sha256")
echo "Signed $apk with the pinned release certificate $expected" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
