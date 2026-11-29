#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

JNI_LIBS_DIR="${ROOT_DIR}/mobile-android/app/src/main/jniLibs"
GENERATED_DIR="${ROOT_DIR}/mobile-android/app/src/main/java/com/thanhan/focusenglish/generated"
SO_PATH="${JNI_LIBS_DIR}/arm64-v8a/libcore.so"

echo "==> Checking prerequisites..."
command -v cargo >/dev/null 2>&1 || { echo "Error: cargo is not installed." >&2; exit 1; }
cargo ndk --version >/dev/null 2>&1 || { echo "Error: cargo-ndk is not installed (cargo install cargo-ndk)." >&2; exit 1; }

mkdir -p "${JNI_LIBS_DIR}/arm64-v8a"
mkdir -p "${GENERATED_DIR}"

echo "==> Building Rust core for arm64-v8a..."
cd "${ROOT_DIR}"
# UniFFI 0.28 reads the ELF symbol table; stripping it can silently produce no bindings.
CARGO_PROFILE_RELEASE_STRIP=none cargo ndk --no-strip -t arm64-v8a -o "${JNI_LIBS_DIR}" build --release -p core --lib

if [[ ! -f "${SO_PATH}" ]]; then
    echo "Error: Expected compiled library not found at ${SO_PATH}" >&2
    exit 1
fi

echo "==> Generating UniFFI Kotlin bindings..."
if command -v uniffi-bindgen >/dev/null 2>&1 && uniffi-bindgen --version 2>/dev/null | grep -q '0\.28\.'; then
    uniffi-bindgen generate \
        --library "${SO_PATH}" \
        --crate core \
        --language kotlin \
        --out-dir "${GENERATED_DIR}"
else
    cargo run -p core --bin uniffi-bindgen -- generate \
        --library "${SO_PATH}" \
        --crate core \
        --language kotlin \
        --out-dir "${GENERATED_DIR}"
fi

if [[ ! -s "${GENERATED_DIR}/uniffi/core/core.kt" ]]; then
    echo "Error: UniFFI did not generate the expected Kotlin bindings." >&2
    exit 1
fi

echo "==> Done!"
echo "    Native lib: ${SO_PATH}"
echo "    Bindings:   ${GENERATED_DIR}"
