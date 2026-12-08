#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_NDK="${ANDROID_NDK:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/27.2.12479018}"
RAYLIB_TAG="6.2"
WORK_DIR="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/kix-raylib-sdk"
SDK_DIR="$ROOT_DIR/dist/raylib-sdk"
ZIP_FILE="$ROOT_DIR/dist/raylib-android-sdk.zip"

if [[ ! -d "$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64" ]]; then
    echo "Android NDK not found at: $ANDROID_NDK" >&2
    exit 1
fi

command -v git >/dev/null
command -v make >/dev/null
command -v zip >/dev/null

rm -rf "$WORK_DIR" "$SDK_DIR" "$ZIP_FILE"
mkdir -p "$WORK_DIR" "$SDK_DIR/include" "$SDK_DIR/arm64-v8a" "$SDK_DIR/armeabi-v7a"

build_one_abi() {
    local abi="$1"
    local raylib_arch="$2"
    local source_dir="$WORK_DIR/raylib-$abi"
    local output_dir="$SDK_DIR/$abi"

    echo "Building raylib $RAYLIB_TAG for $abi"
    git clone --quiet --depth 1 --branch "$RAYLIB_TAG" \
        https://github.com/raysan5/raylib.git "$source_dir"

    make -C "$source_dir/src" \
        PLATFORM=PLATFORM_ANDROID \
        PLATFORM_OS=LINUX \
        ANDROID_ARCH="$raylib_arch" \
        ANDROID_API_VERSION=23 \
        ANDROID_NDK="$ANDROID_NDK" \
        RAYLIB_LIBTYPE=STATIC \
        RAYLIB_BUILD_MODE=RELEASE \
        RAYLIB_RELEASE_PATH="$output_dir"

    test -s "$output_dir/libraylib.a" || {
        echo "Missing static library for $abi" >&2
        exit 1
    }

    if [[ ! -f "$SDK_DIR/LICENSE" ]]; then
        cp "$source_dir/LICENSE" "$SDK_DIR/LICENSE"
    fi

    for header in raylib.h rlgl.h raymath.h rcamera.h rgestures.h; do
        if [[ -f "$source_dir/src/$header" ]]; then
            cp "$source_dir/src/$header" "$SDK_DIR/include/$header"
        fi
    done
}

build_one_abi "arm64-v8a" "arm64"
build_one_abi "armeabi-v7a" "arm"

# NativeActivity glue is shipped separately from the Raylib static archive.
GLUE_SOURCE="$ANDROID_NDK/sources/android/native_app_glue"
test -s "$GLUE_SOURCE/android_native_app_glue.c"
test -s "$GLUE_SOURCE/android_native_app_glue.h"
mkdir -p "$SDK_DIR/native_app_glue"
cp "$GLUE_SOURCE/android_native_app_glue.c" "$GLUE_SOURCE/android_native_app_glue.h" "$SDK_DIR/native_app_glue/"

cat > "$SDK_DIR/README.txt" <<'EOF'
KIX C++ Editor - Raylib Android SDK
Raylib version: 6.2
Targets: arm64-v8a and armeabi-v7a
Minimum Android API used for the static libraries: 23

Contents:
  include/          Raylib public headers
  arm64-v8a/        Android ARM64 static library
  armeabi-v7a/      Android ARM32 static library
  LICENSE           Upstream Raylib license

This SDK is built for Android NativeActivity projects using the Android NDK.
It contains the NDK android_native_app_glue source needed by the in-app APK packager.
Import this ZIP in KIX C++ Editor > Toolchain > Import Raylib SDK ZIP.
The archive deliberately contains no compiler or Android NDK.
EOF

mkdir -p "$ROOT_DIR/dist"
(
    cd "$SDK_DIR"
    zip -qr "$ZIP_FILE" .
)

echo "Raylib Android SDK created:"
ls -lh "$ZIP_FILE"
