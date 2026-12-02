#!/usr/bin/env bash
# Weekly toolchain drift report (Markdown on stdout). Informational only:
# Dependabot opens PRs for Gradle plugins/libraries and GitHub Actions; this
# covers what Dependabot can't see (Gradle wrapper, Android SDK platform).
set -uo pipefail

cur_gradle=$(sed -n 's/.*gradle-\([0-9.]*\)-bin.zip/\1/p' gradle/wrapper/gradle-wrapper.properties)
latest_gradle=$(curl -fsSL https://services.gradle.org/versions/current | python3 -c 'import json,sys; print(json.load(sys.stdin)["version"])' 2>/dev/null || echo "?")

cur_agp=$(sed -n 's/.*com.android.application") version "\([^"]*\)".*/\1/p' build.gradle.kts)
latest_agp=$(curl -fsSL https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml 2>/dev/null |
  grep -o '<version>[0-9.]*</version>' | sed 's/<[^>]*>//g' | sort -V | tail -1)

cur_sdk=$(sed -n 's/.*release(\([0-9]*\)).*/\1/p' app/build.gradle.kts)
SDKM=$(ls -d "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/cmdline-tools/*/bin/sdkmanager 2>/dev/null | sort -V | tail -1)
latest_sdk="?"
[[ -n $SDKM ]] && latest_sdk=$("$SDKM" --list 2>/dev/null | grep -o 'platforms;android-[0-9]*' | sed 's/.*-//' | sort -n | tail -1)

row() { local s="up to date"; [[ $2 != "$3" && $3 != "?" && -n $3 ]] && s="**update available**"; echo "| $1 | $2 | ${3:-?} | $s |"; }

echo "## Toolchain drift"
echo
echo "| Component | Current | Latest | Status |"
echo "|---|---|---|---|"
row "Gradle wrapper" "$cur_gradle" "$latest_gradle"
row "Android Gradle Plugin (stable)" "$cur_agp" "$latest_agp"
row "compileSdk platform" "$cur_sdk" "$latest_sdk"
echo
echo "_Gradle plugin/library and GitHub Actions updates arrive as Dependabot PRs._"
