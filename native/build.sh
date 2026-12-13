#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
tools="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
for spec in x86_64:x86_64-linux-android arm64-v8a:aarch64-linux-android armeabi-v7a:armv7-linux-androideabi x86:i686-linux-android; do
    abi=${spec%:*}
    target=${spec#*:}
    clang=${target/armv7-/armv7a-}
    key=${target//-/_}
    export "CARGO_TARGET_${key^^}_LINKER=$tools/${clang}29-clang"
    export CARGO_TARGET_${key^^}_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
    cargo build --lib --locked --release --target "$target"
    dest="../app/src/main/jniLibs/$abi"
    mkdir -p "$dest"
    cp "${CARGO_TARGET_DIR:-target}/$target/release/libadblock_ffi.so" "$dest/"
done
