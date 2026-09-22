#!/usr/bin/env bash
set -euo pipefail
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
: "${GO:=go}"
mkdir -p "$project_dir/artifacts"
cd "$project_dir/broker"
"$GO" test ./...
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 "$GO" build -trimpath -o ../artifacts/codex-dock-windows-amd64.exe ./cmd/codex-dock
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 "$GO" build -trimpath -o ../artifacts/dock-release.exe ./cmd/dock-release
cd "$project_dir/android"
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
cp app/build/outputs/apk/debug/app-debug.apk ../artifacts/codex-dock-0.1.25-debug.apk
cd "$project_dir/artifacts"
sha256sum codex-dock-windows-amd64.exe codex-dock-0.1.25-debug.apk > SHA256SUMS
