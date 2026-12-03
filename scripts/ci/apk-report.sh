#!/usr/bin/env bash
# APK report + safety checks for the release APK. Writes Markdown to
# $GITHUB_STEP_SUMMARY (or stdout locally) and annotations for problems.
#
#   scripts/ci/apk-report.sh <release.apk> [budget_kb]
#
# Fails when: the APK exceeds the size budget, the release APK is debuggable,
# credential-like files are packaged, or gitleaks finds secrets in its contents.
set -euo pipefail

APK=$1
BUDGET_KB=${2:-300}
WARN_KB=$((BUDGET_KB * 85 / 100))
OUT=${GITHUB_STEP_SUMMARY:-/dev/stdout}
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
APKANALYZER=$(ls -d "$SDK"/cmdline-tools/*/bin/apkanalyzer 2>/dev/null | sort -V | tail -1 || true)
APKSIGNER=$(ls -d "$SDK"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)
fail=0

size=$(stat -c %s "$APK")
kb=$(( (size + 1023) / 1024 ))

# Each SDK tool call starts its own JVM (~1-2 s): run them all, and the gitleaks
# scan of the APK contents, concurrently and collect the results afterwards.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
run_bg() { local name=$1; shift; "$@" >"$tmp/$name" 2>/dev/null & }
if [[ -n $APKANALYZER ]]; then
  run_bg download_size "$APKANALYZER" apk download-size "$APK"
  run_bg summary "$APKANALYZER" apk summary "$APK"
  run_bg min_sdk "$APKANALYZER" manifest min-sdk "$APK"
  run_bg target_sdk "$APKANALYZER" manifest target-sdk "$APK"
  run_bg debuggable "$APKANALYZER" manifest debuggable "$APK"
  run_bg permissions "$APKANALYZER" manifest permissions "$APK"
fi
[[ -n $APKSIGNER ]] && run_bg certs "$APKSIGNER" verify --print-certs "$APK"

secrets_pid=
if command -v gitleaks >/dev/null; then
  (
    unzip -qq "$APK" -d "$tmp/apk"
    for f in "$tmp"/apk/*.dex "$tmp"/apk/resources.arsc; do
      [[ -f $f ]] && strings -n 8 "$f" >"$f.strings.txt"
    done
    gitleaks dir "$tmp/apk" --no-banner --redact --exit-code 1 --report-format sarif \
      --report-path "${APK_GITLEAKS_REPORT:-$tmp/gitleaks.sarif}"
  ) >"$tmp/gitleaks.log" 2>&1 &
  secrets_pid=$!
fi
# wait for the SDK tools only (gitleaks is collected at the end)
for pid in $(jobs -p); do [[ $pid == "$secrets_pid" ]] || wait "$pid" || true; done
val() { cat "$tmp/$1" 2>/dev/null || true; }

{
  echo "## Release APK report"
  echo
  echo "| Metric | Value |"
  echo "|---|---|"
  echo "| File | \`$(basename "$APK")\` |"
  echo "| Size | **${kb} KB** (${size} bytes) |"
  echo "| Budget | ${BUDGET_KB} KB (warn at ${WARN_KB} KB) |"
  if [[ -n $APKANALYZER ]]; then
    dl=$(val download_size)
    echo "| Download size (est.) | $(( ${dl:-0} / 1024 )) KB |"
    read -r app_id version_code version_name < <(val summary | tr '\t' ' ')
    echo "| applicationId | \`$app_id\` |"
    echo "| versionName / versionCode | \`$version_name\` / \`$version_code\` |"
    echo "| minSdk / targetSdk | $(val min_sdk) / $(val target_sdk) |"
    echo "| Debuggable | $(val debuggable) |"
    echo "| Permissions | $(val permissions | sed 's/android.permission.//' | paste -sd ' ' -) |"
  fi
  if [[ -n $APKSIGNER ]]; then
    signer=$(val certs | grep -m1 'certificate DN' | sed 's/.*certificate DN: //' || true)
    echo "| Signer | \`$signer\` |"
  fi
  echo
  echo "<details><summary>Largest entries</summary>"
  echo
  echo '```'
  unzip -lv "$APK" | awk 'NR>3 && NF>=8 && $1 ~ /^[0-9]+$/ {printf "%9d %9d  %s\n", $1, $3, $8}' | sort -rn | head -15 |
    awk 'BEGIN{print "     raw    packed  path"}{print}'
  echo '```'
  echo "</details>"
  echo
} >>"$OUT"

# --- size budget -------------------------------------------------------------
if (( kb > BUDGET_KB )); then
  echo "::error title=APK size budget::Release APK is ${kb} KB, over the ${BUDGET_KB} KB budget."
  fail=1
elif (( kb > WARN_KB )); then
  echo "::warning title=APK size budget::Release APK is ${kb} KB, close to the ${BUDGET_KB} KB budget."
fi

# --- must not be debuggable --------------------------------------------------
if [[ -n $APKANALYZER ]] && [[ $(val debuggable) == "true" ]]; then
  echo "::error title=Debuggable release::Release APK is debuggable."
  fail=1
fi
if [[ -n ${signer:-} && $signer == *"CN=Android Debug"* ]]; then
  echo "::notice title=Signing::Release APK is signed with the debug key (no SIGNING_* secrets configured)."
fi

# --- no credentials packaged -------------------------------------------------
bad=$(unzip -Z1 "$APK" | grep -Ei '\.(jks|keystore|p12|pfx|pem|key|env)$|local\.properties|google-services\.json|keystore\.properties|signing\.properties' || true)
if [[ -n $bad ]]; then
  echo "::error title=Credentials in APK::Credential-like files packaged in the APK: $(echo "$bad" | paste -sd ' ' -)"
  fail=1
fi

# --- secret scan of APK contents (text files + strings from dex/arsc) --------
if [[ -n $secrets_pid ]]; then
  if wait "$secrets_pid"; then
    cat "$tmp/gitleaks.log"
    echo "- Secret scan of APK contents (gitleaks): **clean**" >>"$OUT"
  else
    cat "$tmp/gitleaks.log"
    echo "::error title=Secrets in APK::gitleaks found potential secrets inside the APK (see job log)."
    echo "- Secret scan of APK contents (gitleaks): **FOUND SECRETS**" >>"$OUT"
    fail=1
  fi
else
  echo "::warning::gitleaks not on PATH; skipped APK secret scan."
fi

exit $fail
