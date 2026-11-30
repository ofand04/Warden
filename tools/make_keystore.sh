#!/usr/bin/env bash
# Creates a signing key once, so every release can update the previous install.
# Then add the printed values as repository secrets (Settings > Secrets and variables > Actions).
set -euo pipefail
KS="${1:-warden-release.jks}"
PASS="$(openssl rand -hex 16)"
keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias warden -keyalg RSA -keysize 2048 \
  -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=Warden, O=ofand04"
echo "KEYSTORE_PASSWORD=$PASS"
echo "KEY_PASSWORD=$PASS"
echo "KEY_ALIAS=warden"
echo "KEYSTORE_BASE64 (paste the whole line):"
base64 -w0 "$KS"; echo
echo "Keep $KS private and out of git."
