#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

rm -rf ./android_output_folder

./copy_model_to_assets.sh

cargo ndk -o ./android_output_folder/jniLibs -t arm64-v8a -t x86_64 build --release --lib
cargo run --target "$(rustc -vV | sed -n 's/host: //p')" --bin uniffi-bindgen -- generate \
    --library ./android_output_folder/jniLibs/arm64-v8a/libvec_embed_android.so \
    --language kotlin \
    --out-dir ./android_output_folder/kotlin \
    --config ./uniffi.toml \
    --no-format

# ONNX Runtime's Android build links against the NDK's shared libc++. Copy it
# next to the .so so it is packaged into the APK.
NDK="${ANDROID_NDK_HOME:-/opt/android-ndk}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
for abi in arm64-v8a x86_64; do
    case "$abi" in
        arm64-v8a) triple=aarch64-linux-android ;;
        x86_64) triple=x86_64-linux-android ;;
    esac
    src="$TOOLCHAIN/sysroot/usr/lib/$triple/libc++_shared.so"
    if [ ! -f "$src" ]; then
        echo "vec_embed_android: missing $src" >&2
        exit 1
    fi
    cp "$src" "./android_output_folder/jniLibs/$abi/libc++_shared.so"
done
