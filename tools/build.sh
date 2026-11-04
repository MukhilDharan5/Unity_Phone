#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
command -v python3 >/dev/null || { echo 'Install Python 3 to inventory and package the build.' >&2; exit 1; }
./gradlew :app:dependencyInventory --console=plain "$@"
python3 tools/inventory.py
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :ipc:lintDebug --console=plain "$@"
python3 tools/package.py
