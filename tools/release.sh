#!/usr/bin/env bash
# Requires an existing private keystore. Never substitute a new or random debug key.
set -euo pipefail
: "${ANDROID_HOME:?}" "${BANKAI_KEYSTORE:?}" "${BANKAI_STORE_PASSWORD:?}" "${BANKAI_KEY_ALIAS:?}" "${BANKAI_KEY_PASSWORD:?}"
tools="$ANDROID_HOME/build-tools/35.0.0"
src=app/build/outputs/apk/release/app-release-unsigned.apk
dest=Bankai-Box-2.0.apk
expected="${BANKAI_CERT_SHA256:?}"
[[ "$expected" =~ ^[0-9a-f]{64}$ ]]
package=com.boxhibi.bankai.next
if [[ "${BANKAI_TRIAL:-false}" == true ]]; then package="$package.preview"; fi
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
"$tools/zipalign" -c -P 16 4 "$src"
"$tools/apksigner" sign --ks "$BANKAI_KEYSTORE" --ks-key-alias "$BANKAI_KEY_ALIAS" \
    --ks-pass env:BANKAI_STORE_PASSWORD --key-pass env:BANKAI_KEY_PASSWORD --out "$temp/app.apk" "$src"
"$tools/apksigner" verify --print-certs "$temp/app.apk" > "$temp/details"
grep -Fx "Signer #1 certificate SHA-256 digest: $expected" "$temp/details"
"$tools/aapt" dump badging "$temp/app.apk" > "$temp/info"
grep -F "package: name='$package' versionCode='1' versionName='2.0'" "$temp/info"
if grep -q '^application-debuggable' "$temp/info"; then exit 1; fi
mv "$temp/app.apk" "$dest"
