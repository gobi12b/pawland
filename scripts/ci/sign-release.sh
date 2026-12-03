#!/usr/bin/env bash
# Re-sign a release APK with the real release key and prove it.
#
#   sign-release.sh dist/pawland-vX.Y.Z.apk
#
# Env (from the `release` environment): KEYSTORE_B64, STORE_PW, KEY_ALIAS,
# KEY_PW. Optional: BUILD_TOOLS_VERSION (default 36.0.0, as android-setup),
# RELEASE_CERT_SHA256 to override the pin, for the build job's dry run only
# (refused in the `sign` job). Fails closed: a missing secret, a second signer or a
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

if [[ -n ${RELEASE_CERT_SHA256:-} ]]; then
  [[ ${GITHUB_JOB:-} != sign ]] || { echo "::error::RELEASE_CERT_SHA256 must not be set in the sign job"; exit 1; }
  expected=$RELEASE_CERT_SHA256
else
  expected=$(tr -d ' \n' < "$(dirname "$0")/../../config/release-cert.sha256")
fi
expected=$(tr 'A-F' 'a-f' <<<"$expected")
[[ $expected =~ ^[0-9a-f]{64}$ ]] || { echo "::error::config/release-cert.sha256 is not a SHA-256 hex digest"; exit 1; }

# Pinned build-tools: apksigner's output format changes between versions.
BT="$ANDROID_HOME/build-tools/${BUILD_TOOLS_VERSION:-36.0.0}"
if [[ ! -x $BT/apksigner ]]; then
  SDKM=$(ls -d "$ANDROID_HOME"/cmdline-tools/*/bin/sdkmanager | sort -V | tail -1)
  yes | "$SDKM" --licenses >/dev/null || true
  "$SDKM" "build-tools;${BUILD_TOOLS_VERSION:-36.0.0}" >/dev/null
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
base64 -d <<<"$KEYSTORE_B64" > "$work/release.keystore"

"$BT/zipalign" -P 16 -f 4 "$apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks "$work/release.keystore" --ks-pass env:STORE_PW \
  --ks-key-alias "$KEY_ALIAS" --key-pass env:KEY_PW \
  --out "$work/signed.apk" "$work/aligned.apk"
rm -f "$work/release.keystore"

# Output differs between build-tools versions ("Signer #1 certificate SHA-256
# digest: …" up to 36, "V3.0 Signer: certificate SHA-256 digest: …" from 37),
# so rely only on "Number of signers" and the set of certificate digests.
if ! out=$("$BT/apksigner" verify -v --print-certs "$work/signed.apk" 2>"$work/verify.err"); then
  grep -v '^WARNING' "$work/verify.err" >&2 || true
  echo "::error title=Verify failed::apksigner could not verify the signed APK."
  exit 1
fi
signers=$(sed -n 's/^Number of signers: //p' <<<"$out")
digests=$(grep -oE 'certificate SHA-256 digest: [0-9a-f]{64}' <<<"$out" | awk '{print $4}' | sort -u)
if ! grep -qx 'Verifies' <<<"$out" || [[ $signers != 1 || $digests != "$expected" ]]; then
  printf '%s\n' "$out" | grep -vE 'MD5|SHA-1' >&2
  echo "::error title=Wrong signer::APK has ${signers:-?} signer(s) with certificate(s) '$(tr '\n' ' ' <<<"$digests")'; expected exactly $expected (config/release-cert.sha256)."
  exit 1
fi

mv "$work/signed.apk" "$apk"
(cd "$(dirname "$apk")" && sha256sum "$(basename "$apk")" > "$(basename "$apk").sha256" && cat "$(basename "$apk").sha256")
echo "Signed $apk with the pinned release certificate $expected" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
