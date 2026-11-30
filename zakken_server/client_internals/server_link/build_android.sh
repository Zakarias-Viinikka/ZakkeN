#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

cargo ndk -o ./android_output_folder/jniLibs -t arm64-v8a -t x86_64 build --release
cargo run --bin uniffi-bindgen -- generate \
    --library ./android_output_folder/jniLibs/arm64-v8a/libserver_link.so \
    --language kotlin \
    --out-dir ./android_output_folder/kotlin \
    --config ./uniffi.toml \
    --no-format