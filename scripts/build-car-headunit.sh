#!/usr/bin/env bash
# Build the car head-unit APK.
#
# The embedded LX Music source is a personal audio source and must never be committed.
# Point CLIO_CAR_SOURCE_JS at the local script file; this helper stages it in a temporary
# directory outside the repository, passes that directory to Gradle, and deletes it on exit.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE_JS="${CLIO_CAR_SOURCE_JS:?Set CLIO_CAR_SOURCE_JS to the local LX Music source script path}"
if [[ ! -f "$SOURCE_JS" ]]; then
  echo "LX source script not found: $SOURCE_JS" >&2
  exit 1
fi

STAGE="$(mktemp -d "${TMPDIR:-/tmp}/clio-car-source.XXXXXX")"
cleanup() {
  rm -rf "$STAGE"
  # Gradle copies the staged asset into build intermediates; remove those copies so the
  # personal source script never stays inside the workspace after the build.
  rm -rf "$ROOT/app/build/intermediates/assets/car/mergeCarAssets/car-source" \
         "$ROOT/app/build/intermediates/compressed_assets/car/compressCarAssets/out/assets/car-source"
}
trap cleanup EXIT
mkdir -p "$STAGE/car-source"
cp "$SOURCE_JS" "$STAGE/car-source/lx-source.js"
echo "Staged LX source MD5: $(md5 -q "$STAGE/car-source/lx-source.js" 2>/dev/null || md5sum "$STAGE/car-source/lx-source.js")"

export JAVA_HOME="${JAVA_HOME:-$HOME/.local/jdk-21/jdk-21.0.13.1+2/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Documents/ChatGPT/产品线/共用/android-sdk-37}"
cd "$ROOT"
# shellcheck disable=SC2086
./gradlew :app:assembleCar \
  -PclioCarSourceAssetsDir="$STAGE" \
  ${CLIO_CAR_GRADLE_ARGS:--PclioAllowDebugSigning=true} \
  "$@"
echo "Car APK: $ROOT/app/build/outputs/apk/car/app-car.apk"
