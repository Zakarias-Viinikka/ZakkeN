#!/usr/bin/env bash
set -e
ORIGINAL_CWD="$(pwd)"
cd "$(dirname "$0")"

# Build z_db if present
if [ -d "/home/zakke/ProgStuff/z_db" ]; then
    echo "building z_db..."
    (cd /home/zakke/ProgStuff/z_db && ./build_web_and_android.sh)
fi

./smart_frac_index/build_android.sh
./yrs/build_android.sh
./love_letter/build_android.sh
./text_diff/build_android.sh
./client_table_blueprints/build_android.sh
./cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/build_android.sh
./zakken_server/client_internals/server_link/build_android.sh
./android_app/vec_embed_android/build_android.sh

echo "all android builds done"

# Only reached if every build above succeeded (set -e at the top).
# Copy the fresh outputs into the android project.
echo "copying fresh outputs into android_app..."
(cd android_app && ./update.sh)

cd "$ORIGINAL_CWD"