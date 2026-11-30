#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

cargo ndk -o ./android_output/jniLibs -t arm64-v8a -t x86_64 build --release
cargo run --bin uniffi-bindgen -- generate \
    --library ./android_output/jniLibs/arm64-v8a/librapier2d_wrapper.so \
    --language kotlin \
    --out-dir ./android_output/kotlin \
    --config ./uniffi.toml \
    --no-format
