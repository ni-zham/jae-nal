#!/usr/bin/env bash
# Cross-compiles the Rust core for Android and copies the .so files into
# target/jniLibs/<abi>/, which the Gradle build picks up as jniLibs.
set -euo pipefail

cd "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

OUT_DIR="${OUT_DIR:-target/jniLibs}"
API_LEVEL="${API_LEVEL:-26}"

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="${NDK_HOME:-}"
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  for candidate in "${ANDROID_HOME:-}"/ndk/* "$HOME/Android/Sdk/ndk"/*; do
    if [ -d "$candidate" ]; then
      ANDROID_NDK_HOME="$candidate"
      break
    fi
  done
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "error: ANDROID_NDK_HOME is not set (point it at the NDK root)" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin*) HOST_TAG="darwin-x86_64" ;;
  *)       HOST_TAG="linux-x86_64" ;;
esac
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin"

if ! command -v cargo >/dev/null 2>&1; then
  echo "error: cargo not found in PATH (install Rust from https://rustup.rs)" >&2
  exit 1
fi

build() {
  local abi="$1" target="$2" clang_prefix="$3"
  echo "==> $target"
  case "$target" in
    aarch64-linux-android)
      CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TOOLCHAIN/${clang_prefix}${API_LEVEL}-clang" \
        cargo build --release --target "$target"
      ;;
    armv7-linux-androideabi)
      CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$TOOLCHAIN/${clang_prefix}${API_LEVEL}-clang" \
        cargo build --release --target "$target"
      ;;
    x86_64-linux-android)
      CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$TOOLCHAIN/${clang_prefix}${API_LEVEL}-clang" \
        cargo build --release --target "$target"
      ;;
  esac
  mkdir -p "$OUT_DIR/$abi"
  cp "target/$target/release/libjaenal_core.so" "$OUT_DIR/$abi/"
}

build arm64-v8a   aarch64-linux-android    aarch64-linux-android
build armeabi-v7a armv7-linux-androideabi  armv7a-linux-androideabi
build x86_64      x86_64-linux-android     x86_64-linux-android

echo "==> done: $OUT_DIR"
ls -R "$OUT_DIR"
