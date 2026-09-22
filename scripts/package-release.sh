#!/usr/bin/env bash
# Run in WSL after building the broker and Android release APK.
set -euo pipefail
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
: "${ANDROID_HOME:?Set ANDROID_HOME to Android SDK}"
cd "$project_dir"
# Public certificate thumbprint only; private key stays in the Windows key store.
if [[ -n "${DOCK_SIGNING_THUMBPRINT:-}" ]]; then
 powershell.exe -NoProfile -File "$(wslpath -w "$project_dir/scripts/sign-windows.ps1")" -File "$(wslpath -w "$project_dir/artifacts/codex-dock-windows-amd64.exe")" -Thumbprint "$DOCK_SIGNING_THUMBPRINT"
fi
release_tool="$project_dir/artifacts/dock-release.exe"
unsigned="$project_dir/android/app/build/outputs/apk/release/app-release-unsigned.apk"
version=$(python3 -c 'import json; print(json.load(open("android/app/build/outputs/apk/release/output-metadata.json"))["elements"][0]["versionName"])')
apk="$project_dir/artifacts/codex-dock-$version.apk"
"$release_tool" --sign-apk "$unsigned" --apk-out "$apk" --helper "$project_dir/scripts/sign-apk.py" --java "$JAVA_HOME" --apksigner "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar"
"$JAVA_HOME/bin/java" -jar "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar" verify "$apk"
cd artifacts
sha256sum codex-dock-windows-amd64.exe "codex-dock-$version.apk" > SHA256SUMS
printf "Signed release prepared locally. Install updates manually.\n"
