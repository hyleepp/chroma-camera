#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
python3 tests/check_assets.py
mkdir -p build/tests
classes=build/debug/classes
if [[ ! -e "$classes/dev/local/fieldcamera/Cube.class" ]]; then
    echo 'Run ./build.sh first.' >&2; exit 1
fi
javac -encoding UTF-8 -cp "$classes" -d build/tests tests/CubeCheck.java
java -cp "build/tests:$classes" dev.local.fieldcamera.CubeCheck
