#!/usr/bin/env bash
# Usage: tools/release.sh <versionCode> "<notes>"
# Builds a signed APK and publishes it on the `updates` branch, where the app looks for updates.
set -euo pipefail
code="$1"; notes="$2"
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
./gradlew assembleRelease -PversionCode="$code" --console=plain -q --no-daemon
work="$(mktemp -d)"
git clone -q --depth 1 --branch updates "$(git remote get-url origin)" "$work"
cp app/build/outputs/apk/release/app-release.apk "$work/Limiter.apk"
python3 -c 'import json,sys; print(json.dumps({"versionCode": int(sys.argv[1]), "name": "Limiter 1." + sys.argv[1], "notes": sys.argv[2], "apk": "Limiter.apk"}))' "$code" "$notes" > "$work/latest.json"
git -C "$work" add -A
git -C "$work" -c user.name="Claude" -c user.email="noreply@anthropic.com" commit -qm "Limiter 1.$code"
git -C "$work" push -q origin updates
echo "Published Limiter 1.$code"
