#!/usr/bin/env bash
# Copies the embedding model files (all-MiniLM-L6-v2, the same model embed_server
# uses) from embed_server's fastembed cache into the Android assets folder, where
# Embedder.kt extracts them on first launch. If the cache is missing, downloads
# the same snapshot from Hugging Face instead. Run by build_android.sh.
set -e
cd "$(dirname "$0")"

REPO=Qdrant/all-MiniLM-L6-v2-onnx
SNAPSHOT=d13954661f83248295ba75c1ed411eef3b7b936e
SRC=/home/zakke/ProgStuff/ZakkeN/embed_server/.fastembed_cache/models--Qdrant--all-MiniLM-L6-v2-onnx/snapshots/$SNAPSHOT
DEST=../app/src/main/assets/embed_model
FILES="model.onnx config.json special_tokens_map.json tokenizer_config.json tokenizer.json"

mkdir -p "$DEST"
if [ -f "$SRC/model.onnx" ]; then
    for f in $FILES; do
        cp -L "$SRC/$f" "$DEST/$f"
    done
else
    for f in $FILES; do
        url="https://huggingface.co/$REPO/resolve/$SNAPSHOT/$f"
        if ! curl -fL --retry 3 -o "$DEST/$f" "$url"; then
            echo "vec_embed_android: failed to download $f from $url" >&2
            exit 1
        fi
    done
fi