#!/usr/bin/env bash
# Copies the embedding model files (all-MiniLM-L6-v2, the same model embed_server
# uses) from embed_server's fastembed cache into the Android assets folder, where
# Embedder.kt extracts them on first launch. Run by build_android.sh.
set -e
cd "$(dirname "$0")"

SRC=/home/zakke/ProgStuff/ZakkeN/embed_server/.fastembed_cache/models--Qdrant--all-MiniLM-L6-v2-onnx/snapshots/d13954661f83248295ba75c1ed411eef3b7b936e
DEST=../app/src/main/assets/embed_model

if [ ! -f "$SRC/model.onnx" ]; then
    echo "vec_embed_android: model cache not found at $SRC (run embed_server once to download it)" >&2
    exit 1
fi

mkdir -p "$DEST"
for f in model.onnx config.json special_tokens_map.json tokenizer_config.json tokenizer.json; do
    cp -L "$SRC/$f" "$DEST/$f"
done
