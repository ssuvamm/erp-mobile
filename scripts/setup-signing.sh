#!/usr/bin/env bash
# Create the keys that sign releases and store them as GitHub Actions secrets of your repository. Once per app.
#   bash scripts/setup-signing.sh
# Needs JDK 17, Rust, openssl and a signed-in GitHub CLI. Nothing secret is shown. The originals stay in
# ~/erp-mobile-release: back that folder up. Without it nobody can update an installed app.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
repo="${1:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"
keys="${KEYS_DIR:-$HOME/erp-mobile-release}"
for tool in keytool cargo openssl gh; do command -v "$tool" >/dev/null || { echo "Missing: $tool" >&2; exit 1; }; done
if gh secret list -R "$repo" | grep -q '^KEYSTORE_BASE64'; then echo "$repo already has signing keys. Other keys would cut off everyone who installed the app." >&2; exit 1; fi
if [[ -e "$keys" ]]; then echo "$keys already exists. Move it away, or add those keys by hand with docs/RELEASE.md." >&2; exit 1; fi

mkdir -p "$keys"
openssl rand -hex 24 | tr -d '\r\n' > "$keys/password.txt"
export KEYSTORE_PASSWORD; KEYSTORE_PASSWORD="$(cat "$keys/password.txt")"
keytool -genkeypair -keystore "$keys/release.jks" -storetype PKCS12 -storepass:env KEYSTORE_PASSWORD \
    -alias erp-mobile -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=ERP Mobile" 2>/dev/null
cargo run --quiet --locked -p erp-core --bin manifest -- keygen "$keys/update.secret" > "$keys/update.public"

base64 < "$keys/release.jks" | tr -d '\r\n' | gh secret set KEYSTORE_BASE64 -R "$repo"
gh secret set KEYSTORE_PASSWORD -R "$repo" < "$keys/password.txt"
gh secret set KEY_PASSWORD -R "$repo" < "$keys/password.txt"
printf erp-mobile | gh secret set KEY_ALIAS -R "$repo"
tr -d '\r\n' < "$keys/update.secret" | gh secret set UPDATE_SIGNING_KEY -R "$repo"
gh variable set UPDATE_KEY -R "$repo" --body "$(tr -d '\r\n' < "$keys/update.public")"
gh variable set MIN_VERSION_CODE -R "$repo" --body 0
gh variable set RELEASE_ENABLED -R "$repo" --body true
gh variable set PUBLISH_RELEASES -R "$repo" --body true
echo "Done. Copy the folder $keys to a safe place that is not this computer."
