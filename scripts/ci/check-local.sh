#!/usr/bin/env bash
# Run the same static checks as CI before pushing:
#   scripts/ci/check-local.sh          # ktlint gate + detekt (fast, no Gradle)
#   scripts/ci/check-local.sh --all    # + Android Lint + unit tests
# Needs Java on PATH or JAVA_HOME (e.g. JAVA_HOME=/snap/android-studio/current/jbr).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
TOOLS=$(scripts/ci/install-tools.sh ktlint detekt | tail -1)
git fetch -q origin main
mkdir -p build

# detekt and ktlint are independent: run detekt in the background meanwhile.
java -jar "$TOOLS/detekt-cli.jar" --input app/src/main/java,app/src/test/java \
  --build-upon-default-config --config config/detekt/detekt.yml \
  --baseline config/detekt/baseline.xml >build/detekt.txt 2>&1 &
detekt_pid=$!

echo "== ktlint (findings on lines changed vs origin/main fail) =="
"$TOOLS/ktlint" "app/src/**/*.kt" "**/*.kts" --relative --reporter=json,output=build/ktlint.json >/dev/null 2>&1 || true
rc=0
python3 scripts/ci/ktlint_gate.py build/ktlint.json origin/main >build/ktlint-gate.txt || rc=1
grep -v '^(pre-existing)' build/ktlint-gate.txt || true

echo "== detekt (baseline: config/detekt/baseline.xml) =="
wait "$detekt_pid" || rc=1
grep -v '^WARNING' build/detekt.txt || true
if (( rc )); then echo "Static checks FAILED (see above)."; exit 1; fi

if [[ ${1:-} == --all ]]; then
  echo "== Android Lint + unit tests (one Gradle run, tasks in parallel) =="
  ./gradlew lintDebug testDebugUnitTest
fi
echo "All checks passed."
