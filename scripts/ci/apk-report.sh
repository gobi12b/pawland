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

{
  echo "## Release APK report"
  echo
  echo "| Metric | Value |"
  echo "|---|---|"
  echo "| File | \`$(basename "$APK")\` |"
  echo "| Size | **${kb} KB** (${size} bytes) |"
  echo "| Budget | ${BUDGET_KB} KB (warn at ${WARN_KB} KB) |"
  if [[ -n $APKANALYZER ]]; then
    exec 3>&2 2>/dev/null # silence JVM warnings from the SDK tools in this block
    echo "| Download size (est.) | $(( $("$APKANALYZER" apk download-size "$APK") / 1024 )) KB |"
    read -r app_id version_code version_name < <("$APKANALYZER" apk summary "$APK" | tr '\t' ' ')
    echo "| applicationId | \`$app_id\` |"
    echo "| versionName / versionCode | \`$version_name\` / \`$version_code\` |"
    echo "| minSdk / targetSdk | $("$APKANALYZER" manifest min-sdk "$APK") / $("$APKANALYZER" manifest target-sdk "$APK") |"
    echo "| Debuggable | $("$APKANALYZER" manifest debuggable "$APK") |"
    echo "| Permissions | $("$APKANALYZER" manifest permissions "$APK" | sed 's/android.permission.//' | paste -sd ' ' -) |"
  fi
  if [[ -n $APKSIGNER ]]; then
    signer=$("$APKSIGNER" verify --print-certs "$APK" | grep -m1 'certificate DN' | sed 's/.*certificate DN: //')
    echo "| Signer | \`$signer\` |"
  fi
  [[ -n $APKANALYZER ]] && exec 2>&3 3>&-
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
if [[ -n $APKANALYZER ]] && [[ $("$APKANALYZER" manifest debuggable "$APK") == "true" ]]; then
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
if command -v gitleaks >/dev/null; then
  work=$(mktemp -d)
  unzip -qq "$APK" -d "$work/apk"
  for f in "$work"/apk/*.dex "$work"/apk/resources.arsc; do
    [[ -f $f ]] && strings -n 8 "$f" >"$f.strings.txt"
  done
  if gitleaks dir "$work/apk" --no-banner --redact --exit-code 1 --report-format sarif --report-path "${APK_GITLEAKS_REPORT:-$work/gitleaks.sarif}"; then
    echo "- Secret scan of APK contents (gitleaks): **clean**" >>"$OUT"
  else
    echo "::error title=Secrets in APK::gitleaks found potential secrets inside the APK (see job log)."
    echo "- Secret scan of APK contents (gitleaks): **FOUND SECRETS**" >>"$OUT"
    fail=1
  fi
  rm -rf "$work"
else
  echo "::warning::gitleaks not on PATH; skipped APK secret scan."
fi

exit $fail
