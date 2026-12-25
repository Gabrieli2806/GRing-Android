#!/usr/bin/env bash
# Builds the Rust core for Android and its Kotlin bindings. Run it once before Gradle, and again
# after a change in core/. Both outputs are generated, so git ignores them:
#   app/src/main/jniLibs/<abi>/libgring_core.so
#   app/src/main/generated/com/gabrieli2806/gring/core/gring_core.kt
# Needs Rust with the targets aarch64-linux-android and x86_64-linux-android, and the Android NDK.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${LOCALAPPDATA:-$HOME}/Android/Sdk}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "${SDK//\\//}"/ndk/* | sort -V | tail -1)}"
NDK="${NDK//\\//}"
BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)"
case "$(uname -s)" in MINGW*|MSYS*) CMD=.cmd; EXE=.exe; BIN="$(cygpath -m "$BIN")"; HOST=gring_core.dll ;; Darwin) CMD=; EXE=; HOST=libgring_core.dylib ;; *) CMD=; EXE=; HOST=libgring_core.so ;; esac

# Android 15+ can use 16 KB memory pages, and a library must be aligned for them.
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
for T in aarch64-linux-android x86_64-linux-android; do
  U="${T//-/_}"
  export "CC_$U=$BIN/${T}26-clang$CMD" "AR_$U=$BIN/llvm-ar$EXE" "CARGO_TARGET_$(echo "$U" | tr a-z A-Z)_LINKER=$BIN/${T}26-clang$CMD"
done
cargo build --locked --release --lib --target aarch64-linux-android --target x86_64-linux-android
unset RUSTFLAGS
APP=../app/src/main
mkdir -p "$APP/jniLibs/arm64-v8a" "$APP/jniLibs/x86_64" "$APP/generated"
cp target/aarch64-linux-android/release/libgring_core.so "$APP/jniLibs/arm64-v8a/"
cp target/x86_64-linux-android/release/libgring_core.so "$APP/jniLibs/x86_64/"

# The bindings are read from a library for this computer.
cargo build --locked
./target/debug/uniffi-bindgen$EXE generate --library --language kotlin --no-format --out-dir "$APP/generated" "target/debug/$HOST"
test -s "$APP/generated/com/gabrieli2806/gring/core/gring_core.kt"
ls -l "$APP"/jniLibs/*/*.so
