#!/bin/bash
set -e
cd "$(dirname "$0")"

RED='\033[0;31m'
NC='\033[0m'

ZAKKEN=/home/zakke/ProgStuff/ZakkeN
Z_DB=/home/zakke/ProgStuff/z_db

ABIS=("arm64-v8a" "x86_64")
KOTLIN_DEST="app/src/main/java"

CHANGED=0
declare -A OLD_HASHES
FILES_TO_CHECK=()

capture_hash() {
    local file="$1"
    FILES_TO_CHECK+=("$file")
    if [ -f "$file" ]; then
        OLD_HASHES["$file"]=$(md5sum "$file" | awk '{print $1}')
    else
        OLD_HASHES["$file"]=""
    fi
}

# Check sources across all ABIs and Kotlin destinations
SOURCES=(
    "$Z_DB/db_wrapper/android_output/kotlin/com/z_db/android_mascot/db_wrapper.kt"
    "$Z_DB/db_wrapper/android_output/kotlin/uniffi/protocol/protocol.kt"
    "$ZAKKEN/client_table_blueprints/android_output/kotlin/rustlib/client_table_blueprints/client_table_blueprints.kt"
    "$ZAKKEN/smart_frac_index/android_output_folder/kotlin/rustlib/smart_frac_index/smart_frac_index.kt"
    "$ZAKKEN/yrs/android_output_folder/kotlin/rustlib/my_yrs_lib/my_yrs_lib.kt"
    "$ZAKKEN/love_letter/android_output_folder/kotlin/rustlib/love_letter/love_letter.kt"
    "$ZAKKEN/text_diff/android_output_folder/kotlin/rustlib/text_diff/text_diff.kt"
    "$ZAKKEN/cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/android_output/kotlin/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt"
    "$ZAKKEN/zakken_server/client_internals/server_link/android_output_folder/kotlin/rustlib/server_link/server_link.kt"
    "$ZAKKEN/android_app/vec_embed_android/android_output_folder/kotlin/rustlib/vec_embed_android/vec_embed_android.kt"
    "$ZAKKEN/cqrs_state_synchronization/web_interface/markdown_web_output/cm_bridge.js"
)

for abi in "${ABIS[@]}"; do
    SOURCES+=(
        "$Z_DB/db_wrapper/android_output/jniLibs/$abi/libdb_wrapper.so"
        "$Z_DB/protocol/output_for_android/jniLibs/$abi/libprotocol.so"
        "$ZAKKEN/client_table_blueprints/android_output/jniLibs/$abi/libclient_table_blueprints.so"
        "$ZAKKEN/smart_frac_index/android_output_folder/jniLibs/$abi/libsmart_frac_index.so"
        "$ZAKKEN/yrs/android_output_folder/jniLibs/$abi/libmy_yrs_lib.so"
        "$ZAKKEN/love_letter/android_output_folder/jniLibs/$abi/liblove_letter.so"
        "$ZAKKEN/text_diff/android_output_folder/jniLibs/$abi/libtext_diff.so"
        "$ZAKKEN/cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/android_output/jniLibs/$abi/libdata_builder_for_operations_that_need_to_be_correct.so"
        "$ZAKKEN/zakken_server/client_internals/server_link/android_output_folder/jniLibs/$abi/libserver_link.so"
        "$ZAKKEN/android_app/vec_embed_android/android_output_folder/jniLibs/$abi/libvec_embed_android.so"
        "$ZAKKEN/android_app/vec_embed_android/android_output_folder/jniLibs/$abi/libc++_shared.so"
    )
done

MISSING=()
for src in "${SOURCES[@]}"; do
    [ -f "$src" ] || MISSING+=("$src")
done
if [ "${#MISSING[@]}" -ne 0 ]; then
    echo -e "${RED}Error: the following build outputs are missing:${NC}" >&2
    for src in "${MISSING[@]}"; do
        echo -e "${RED}  $src${NC}" >&2
    done
    echo -e "${RED}Did the corresponding build_android.sh run? Nothing was touched.${NC}" >&2
    exit 1
fi

copy_file() {
    local src="$1"
    local dest="$2"
    cp "$src" "$dest"
}

echo "Updating native libraries and bindings from local builds..."

for abi in "${ABIS[@]}"; do
    dest="app/src/main/jniLibs/$abi"
    capture_hash "$dest/libdb_wrapper.so"
    capture_hash "$dest/libprotocol.so"
    capture_hash "$dest/libclient_table_blueprints.so"
    capture_hash "$dest/libsmart_frac_index.so"
    capture_hash "$dest/libmy_yrs_lib.so"
    capture_hash "$dest/liblove_letter.so"
    capture_hash "$dest/libtext_diff.so"
    capture_hash "$dest/libdata_builder_for_operations_that_need_to_be_correct.so"
    capture_hash "$dest/libserver_link.so"
    capture_hash "$dest/libvec_embed_android.so"
    capture_hash "$dest/libc++_shared.so"
done

capture_hash "$KOTLIN_DEST/com/z_db/android_mascot/db_wrapper.kt"
capture_hash "$KOTLIN_DEST/rustlib/client_table_blueprints/client_table_blueprints.kt"
capture_hash "$KOTLIN_DEST/rustlib/smart_frac_index/smart_frac_index.kt"
capture_hash "$KOTLIN_DEST/rustlib/my_yrs_lib/my_yrs_lib.kt"
capture_hash "$KOTLIN_DEST/rustlib/love_letter/love_letter.kt"
capture_hash "$KOTLIN_DEST/rustlib/text_diff/text_diff.kt"
capture_hash "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt"
capture_hash "$KOTLIN_DEST/rustlib/server_link/server_link.kt"
capture_hash "$KOTLIN_DEST/rustlib/vec_embed_android/vec_embed_android.kt"
capture_hash "app/src/main/assets/markdown_web_output/cm_bridge.js"

# -- Clear old versions --
rm -rf "$KOTLIN_DEST/com/z_db/android_mascot"
rm -rf "$KOTLIN_DEST/rustlib/client_table_blueprints"
rm -rf "$KOTLIN_DEST/rustlib/smart_frac_index"
rm -rf "$KOTLIN_DEST/rustlib/my_yrs_lib"
rm -rf "$KOTLIN_DEST/uniffi/protocol"
rm -rf "$KOTLIN_DEST/rustlib/love_letter"
rm -rf "$KOTLIN_DEST/rustlib/text_diff"
rm -rf "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct"
rm -rf "$KOTLIN_DEST/rustlib/server_link"
rm -rf "$KOTLIN_DEST/rustlib/vec_embed_android"
rm -rf "$KOTLIN_DEST/rustlib/embed_local"

for abi in "${ABIS[@]}"; do
    rm -f "app/src/main/jniLibs/$abi"/libmy_yrs_lib-*.so
    rm -f "app/src/main/jniLibs/$abi"/libwasm_streams-*.so
    mkdir -p "app/src/main/jniLibs/$abi"
done

# -- Recreate Kotlin destination folders --
mkdir -p "$KOTLIN_DEST/com/z_db/android_mascot"
mkdir -p "$KOTLIN_DEST/rustlib/client_table_blueprints"
mkdir -p "$KOTLIN_DEST/rustlib/smart_frac_index"
mkdir -p "$KOTLIN_DEST/rustlib/my_yrs_lib"
mkdir -p "$KOTLIN_DEST/uniffi/protocol"
mkdir -p "$KOTLIN_DEST/rustlib/love_letter"
mkdir -p "$KOTLIN_DEST/rustlib/text_diff"
mkdir -p "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct"
mkdir -p "$KOTLIN_DEST/rustlib/server_link"
mkdir -p "$KOTLIN_DEST/rustlib/vec_embed_android"

# -- Copy SO files for all ABIs --
for abi in "${ABIS[@]}"; do
    dest="app/src/main/jniLibs/$abi"
    copy_file "$Z_DB/db_wrapper/android_output/jniLibs/$abi/libdb_wrapper.so" "$dest/libdb_wrapper.so"
    copy_file "$Z_DB/protocol/output_for_android/jniLibs/$abi/libprotocol.so" "$dest/libprotocol.so"
    copy_file "$ZAKKEN/client_table_blueprints/android_output/jniLibs/$abi/libclient_table_blueprints.so" "$dest/libclient_table_blueprints.so"
    copy_file "$ZAKKEN/smart_frac_index/android_output_folder/jniLibs/$abi/libsmart_frac_index.so" "$dest/libsmart_frac_index.so"
    copy_file "$ZAKKEN/yrs/android_output_folder/jniLibs/$abi/libmy_yrs_lib.so" "$dest/libmy_yrs_lib.so"
    copy_file "$ZAKKEN/love_letter/android_output_folder/jniLibs/$abi/liblove_letter.so" "$dest/liblove_letter.so"
    copy_file "$ZAKKEN/text_diff/android_output_folder/jniLibs/$abi/libtext_diff.so" "$dest/libtext_diff.so"
    copy_file "$ZAKKEN/cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/android_output/jniLibs/$abi/libdata_builder_for_operations_that_need_to_be_correct.so" "$dest/libdata_builder_for_operations_that_need_to_be_correct.so"
    copy_file "$ZAKKEN/zakken_server/client_internals/server_link/android_output_folder/jniLibs/$abi/libserver_link.so" "$dest/libserver_link.so"
    copy_file "$ZAKKEN/android_app/vec_embed_android/android_output_folder/jniLibs/$abi/libvec_embed_android.so" "$dest/libvec_embed_android.so"
    copy_file "$ZAKKEN/android_app/vec_embed_android/android_output_folder/jniLibs/$abi/libc++_shared.so" "$dest/libc++_shared.so"

    for f in "$ZAKKEN"/client_table_blueprints/android_output/jniLibs/$abi/libmy_yrs_lib-*.so; do
        [ -f "$f" ] && cp "$f" "$dest/"
    done
    for f in "$ZAKKEN"/yrs/android_output_folder/jniLibs/$abi/libwasm_streams-*.so; do
        [ -f "$f" ] && cp "$f" "$dest/"
    done
done

# -- Kotlin bindings --
copy_file "$Z_DB/db_wrapper/android_output/kotlin/com/z_db/android_mascot/db_wrapper.kt" \
          "$KOTLIN_DEST/com/z_db/android_mascot/db_wrapper.kt"
copy_file "$Z_DB/db_wrapper/android_output/kotlin/uniffi/protocol/protocol.kt" \
          "$KOTLIN_DEST/uniffi/protocol/protocol.kt"
copy_file "$ZAKKEN/client_table_blueprints/android_output/kotlin/rustlib/client_table_blueprints/client_table_blueprints.kt" \
          "$KOTLIN_DEST/rustlib/client_table_blueprints/client_table_blueprints.kt"
sed -i 's/uniffi\.my_yrs_lib/rustlib.my_yrs_lib/g' \
    "$KOTLIN_DEST/rustlib/client_table_blueprints/client_table_blueprints.kt"

copy_file "$ZAKKEN/smart_frac_index/android_output_folder/kotlin/rustlib/smart_frac_index/smart_frac_index.kt" \
          "$KOTLIN_DEST/rustlib/smart_frac_index/smart_frac_index.kt"

copy_file "$ZAKKEN/yrs/android_output_folder/kotlin/rustlib/my_yrs_lib/my_yrs_lib.kt" \
          "$KOTLIN_DEST/rustlib/my_yrs_lib/my_yrs_lib.kt"

copy_file "$ZAKKEN/love_letter/android_output_folder/kotlin/rustlib/love_letter/love_letter.kt" \
          "$KOTLIN_DEST/rustlib/love_letter/love_letter.kt"
sed -i 's/uniffi\.my_yrs_lib/rustlib.my_yrs_lib/g' \
    "$KOTLIN_DEST/rustlib/love_letter/love_letter.kt"

copy_file "$ZAKKEN/text_diff/android_output_folder/kotlin/rustlib/text_diff/text_diff.kt" \
          "$KOTLIN_DEST/rustlib/text_diff/text_diff.kt"
sed -i 's/uniffi\.text_diff/rustlib.text_diff/g' \
    "$KOTLIN_DEST/rustlib/text_diff/text_diff.kt"
sed -i 's/uniffi\.my_yrs_lib/rustlib.my_yrs_lib/g' \
    "$KOTLIN_DEST/rustlib/text_diff/text_diff.kt"

copy_file "$ZAKKEN/cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/android_output/kotlin/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt" \
          "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt"
sed -i 's/uniffi\.my_yrs_lib/rustlib.my_yrs_lib/g' \
    "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt"
sed -i 's/uniffi\.text_diff/rustlib.text_diff/g' \
    "$KOTLIN_DEST/rustlib/data_builder_for_operations_that_need_to_be_correct/data_builder_for_operations_that_need_to_be_correct.kt"

copy_file "$ZAKKEN/zakken_server/client_internals/server_link/android_output_folder/kotlin/rustlib/server_link/server_link.kt" \
          "$KOTLIN_DEST/rustlib/server_link/server_link.kt"

copy_file "$ZAKKEN/android_app/vec_embed_android/android_output_folder/kotlin/rustlib/vec_embed_android/vec_embed_android.kt" \
          "$KOTLIN_DEST/rustlib/vec_embed_android/vec_embed_android.kt"

# -- CM6 JS bundle (markdown_js/src/editor.js, built by rebuild_markdown.sh) --
mkdir -p "app/src/main/assets/markdown_web_output"
copy_file "$ZAKKEN/cqrs_state_synchronization/web_interface/markdown_web_output/cm_bridge.js" \
          "app/src/main/assets/markdown_web_output/cm_bridge.js"

# -- Change detection --
for file in "${FILES_TO_CHECK[@]}"; do
    if [ -f "$file" ]; then
        new_hash=$(md5sum "$file" | awk '{print $1}')
    else
        new_hash=""
    fi
    old_hash="${OLD_HASHES[$file]}"
    if [ "$old_hash" != "$new_hash" ]; then
        CHANGED=1
        break
    fi
done

echo "Done! Native infrastructure synchronized for Zndroid."

if [ $CHANGED -eq 1 ]; then
    echo "a change was made"
else
    echo "nothing changed"
fi

if [ -x ./schema_drift_detector/check.sh ]; then
    echo
    echo "schema drift check (warn-only):"
    ./schema_drift_detector/check.sh --warn-only || true
fi