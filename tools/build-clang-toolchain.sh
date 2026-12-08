#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$(readlink -f "$0")")/.." && pwd)"
ARCH="$1"
if [[ "$ARCH" != "aarch64" && "$ARCH" != "arm" ]]; then
    echo "Usage: build-clang-toolchain.sh aarch64|arm" >&2
    exit 2
fi

WORK_DIR="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/kix-termux-$ARCH"
TERMUX_DIR="$WORK_DIR/termux-packages"
EXTRACT_DIR="$WORK_DIR/extracted"
BUNDLE_DIR="$WORK_DIR/bundle"
DIST_DIR="$ROOT_DIR/dist/toolchains"
ZIP_NAME="kix-clang-$ARCH.zip"

rm -rf "$WORK_DIR"
mkdir -p "$WORK_DIR" "$EXTRACT_DIR" "$BUNDLE_DIR" "$DIST_DIR"

echo "Cloning the official Termux package recipes"
git clone --depth 1 https://github.com/termux/termux-packages.git "$TERMUX_DIR"

python3 - "$TERMUX_DIR/scripts/properties.sh" "$TERMUX_DIR/packages/libllvm/build.sh" <<'PY'
from pathlib import Path
import sys

properties = Path(sys.argv[1])
text = properties.read_text()
old = 'TERMUX_APP__PACKAGE_NAME="com.termux"'
new = 'TERMUX_APP__PACKAGE_NAME="com.kix.cpp"'
if old not in text:
    raise SystemExit("Could not locate the Termux app package-name setting")
properties.write_text(text.replace(old, new, 1))

recipe = Path(sys.argv[2])
text = recipe.read_text()
changes = [
    ("-DLLVM_TARGETS_TO_BUILD=all", "-DLLVM_TARGETS_TO_BUILD=AArch64;ARM;X86"),
    ("-DLLVM_EXPERIMENTAL_TARGETS_TO_BUILD=ARC;CSKY;M68k;VE", "-DLLVM_EXPERIMENTAL_TARGETS_TO_BUILD="),
    ("-DLLVM_ENABLE_PROJECTS='clang;clang-tools-extra;lldb;mlir'", "-DLLVM_ENABLE_PROJECTS='clang;clang-tools-extra'"),
    ('local llvm_projects="clang;clang-tools-extra;compiler-rt;lld;lldb;mlir;openmp;polly"',
     'local llvm_projects="clang;clang-tools-extra;compiler-rt;lld"'),
    ("lldb-tblgen llvm-tblgen mlir-tblgen mlir-linalg-ods-yaml-gen", "llvm-tblgen"),
]
for old, new in changes:
    if old not in text:
        raise SystemExit("Could not locate expected LLVM build setting: " + old)
    text = text.replace(old, new, 1)
recipe.write_text(text)
PY

if [[ "${CI:-false}" == "true" ]]; then
    echo "Freeing runner disk space using the Termux CI cleanup helper"
    CI=true "$TERMUX_DIR/scripts/free-space.sh"
fi

echo "Preparing host utilities and the official Termux package-builder container"
sudo apt-get update
sudo apt-get install -y zip unzip
docker pull ghcr.io/termux/package-builder:latest

(
    cd "$TERMUX_DIR"
    ./scripts/run-docker.sh ./build-package.sh -F -C -j 2 -a "$ARCH" -o output libllvm ndk-sysroot libandroid-stub
)

mapfile -t DEBS < <(find "$TERMUX_DIR/output" -type f -name '*.deb' -print | sort)
if [[ "${#DEBS[@]}" -eq 0 ]]; then
    echo "Termux package build completed without producing any .deb packages." >&2
    exit 1
fi

echo "Extracting ${#DEBS[@]} package archives into a single KIX prefix"
for deb in "${DEBS[@]}"; do
    dpkg-deb -x "$deb" "$EXTRACT_DIR"
done

TERMUX_PREFIX="$EXTRACT_DIR/data/data/com.kix.cpp/files/usr"
for required in bin/clang++ bin/clangd lib/libc++_shared.so include/c++/v1 include/android lib/clang; do
    if [[ ! -e "$TERMUX_PREFIX/$required" ]]; then
        echo "Missing required toolchain component: $required" >&2
        exit 1
    fi
done

mkdir -p "$BUNDLE_DIR"
cp -aL "$TERMUX_PREFIX" "$BUNDLE_DIR/usr"
printf '{"abi":"%s","prefix":"/data/data/com.kix.cpp/files/usr","source":"termux-packages","llvm":"21.x"}\n' "$ARCH" > "$BUNDLE_DIR/metadata.json"

if [[ "$ARCH" == "aarch64" ]]; then EXPECTED_MACHINE="AArch64"; else EXPECTED_MACHINE="ARM"; fi
for tool in clang++ clangd; do
    test -x "$BUNDLE_DIR/usr/bin/$tool"
    MACHINE="$(readelf -h "$BUNDLE_DIR/usr/bin/$tool" | awk -F: '/Machine:/ {gsub(/^[ \t]+/, "", $2); print $2}')"
    if [[ "$MACHINE" != "$EXPECTED_MACHINE" ]]; then
        echo "$tool has wrong ELF machine '$MACHINE'; expected '$EXPECTED_MACHINE'." >&2
        exit 1
    fi
done

test -s "$BUNDLE_DIR/usr/lib/libc++_shared.so"
test -d "$BUNDLE_DIR/usr/include/c++/v1"
test -d "$BUNDLE_DIR/usr/lib/clang"

mkdir -p "$DIST_DIR"
rm -f "$DIST_DIR/$ZIP_NAME"
(
    cd "$BUNDLE_DIR"
    zip -qr "$DIST_DIR/$ZIP_NAME" usr metadata.json
)
unzip -tq "$DIST_DIR/$ZIP_NAME"
echo "KIX Clang/Clangd toolchain ready:"
ls -lh "$DIST_DIR/$ZIP_NAME"
