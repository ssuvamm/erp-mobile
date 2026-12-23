#!/usr/bin/env bash
# The text of a release page: that version's section of CHANGES.md, then how to install it.
#   bash scripts/release-notes.sh 0.1.0 owner/repository
set -euo pipefail
cd "$(dirname "$0")/.."
version="$1"; at="https://github.com/$2/blob/v$version"
notes="$(awk -v v="## $version •" 'index($0, v) == 1 { on = 1; next } on && /^## / { exit } on' CHANGES.md)"
[[ -n "${notes//[[:space:]]/}" ]] || { echo "CHANGES.md has no section for $version" >&2; exit 1; }
printf '%s\n' "$notes" | grep -v '^The previews that led here' | sed "s|](docs/|]($at/docs/|g"
cat <<END

### Install

Download **erp-mobile.apk** below on an arm64 phone with Android 8 or newer and open it. If you have the app already, it offers this version by itself. No ERPNext site at hand? Choose **Look around with sample data**.

\`SHA256SUMS\` lets you check the download. \`manifest.json\` and its signature are for the updates inside the app.

Something wrong or missing? [Tell us](https://github.com/$2/issues/new/choose).
END
