#!/usr/bin/env bash
# Fail if credential-like files are tracked in git (gitleaks covers text
# secrets; this catches binary keystores and well-known config files).
set -euo pipefail

pattern='\.(jks|keystore|p12|pfx|pem|key|der|mobileprovision)$|(^|/)(local\.properties|\.env(\..*)?|google-services\.json|GoogleService-Info\.plist|service-account.*\.json|keystore\.properties|signing\.properties)$'

hits=$(git ls-files | grep -Ei "$pattern" || true)
if [[ -n $hits ]]; then
  while IFS= read -r f; do
    echo "::error file=$f,title=Forbidden file::Credential-like file is committed: $f. Remove it from git history and rotate it."
  done <<<"$hits"
  exit 1
fi
echo "No credential-like files tracked."
