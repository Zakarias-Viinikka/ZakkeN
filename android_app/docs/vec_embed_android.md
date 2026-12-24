# vec_embed_android: on-device embeddings and semantic search

Built 2026-12-24. The Android counterpart of web's `vec_embed/`: same model, same page shape, same threshold behaviour, but it embeds on the phone instead of calling embed_server.

## What runs

- Every page has a 384-float vector in `pages.vec_embed` (BLOB, raw little-endian f32). A page's vector is its block contents (title included, in row order) joined with newlines and run through all-MiniLM-L6-v2. It is derived data: `setPageVecEmbed` writes the column only, no love letter, no menu tick, same as web's `update_vec_embed`.
- Recalc: `recalcPageFromBlockTexts(pageId, texts)` skips an empty block list, embeds, writes. `recalcAllPages()` flushes every open session first, then walks `getAllPageIds()` and `getBlocksForPageOrdered(pageId)` from the db.
- Periodic: `spawnTaskToRecalcVecEmbeddingsEveryMinute` waits 60 s, then re-embeds the pages in `OpenPageRegistry` from `session.rows` (textFieldValue.text). Started in `MainApplication` after `Embedder.init`, like web's `task.rs`.
- Semantic search: `semanticSearch(query)` embeds the query, reads `getAllPageVecEmbeds()` (enabled pages with a non-empty vec_embed), cosine-sorts, fills titles via `getTitlesForPageIds` (falls back to page id). Empty store is the error "no embeddings stored yet, click recalc all pages". The UI is `SearchPage` (route `search`, opened by the magnifier on NavPage): direct fts5 field (`searchBlocks`) and semantic field side by side, slider 0..0.5 default 0.05, direct hits first then semantic hits at or above the threshold skipping seen pages, score shown on both.
- `Recalc all pages` row in Settings (Developer section, debug only) calls `recalcAllPages()`, with the same two popups web's dev button shows.

---

## The Rust crate

`android_app/vec_embed_android` (crate `vec_embed_android`, UniFFI package `rustlib.vec_embed_android`), modelled on `smart_frac_index`. Exports `initEmbedder(modelDir)`, `embedderReady()`, `embedBlocks(blocks): Vec<u8>`. One global `Mutex<TextEmbedding>`; `embedBlocks` joins blocks with "\n" and rejects an empty list (embed_server's 400).

Dependencies: `fastembed` 7.8.1 with `default-features = false`, features `onig` + `ort-download-binaries-rustls-tls`; `ort-sys =2.0.0-rc.15` with `lax-feature-matching` only on Android. fastembed 7.8.1 is what embed_server's Cargo.toml pins (the lock resolves 7.8.2). ort-sys ships static ONNX Runtime builds for aarch64-linux-android and x86_64-linux-android (nnapi) and downloads them at build time; they are built with nnapi while fastembed asks for no execution provider, so `lax-feature-matching` is required or the build refuses the closest prebuilt. The ort Android build links `c++_shared`, so `build_android.sh` copies the NDK's `libc++_shared.so` into `android_output_folder/jniLibs/<abi>/` and `update.sh` ships it into `app/src/main/jniLibs`.

Model loading: `try_new_from_user_defined` with `Pooling::Mean` and `AutoDevicePolicy::PreferCPU`, files read from a directory. No hf-hub, no download on the device.

---

## Wiring

- Model files (model.onnx, config.json, special_tokens_map.json, tokenizer_config.json, tokenizer.json) live in `app/src/main/assets/embed_model/` (90 MB onnx). `vec_embed_android/copy_model_to_assets.sh` copies them from `embed_server/.fastembed_cache` and is run by `build_android.sh`. `Embedder.init(context)` extracts them to `filesDir/embed_model` when missing or size differs, then calls `initEmbedder`. `Embedder.embedBlocks` runs on Dispatchers.IO.
- `build_all_android.sh` runs `android_app/vec_embed_android/build_android.sh`; `android_app/update.sh` copies `libvec_embed_android.so`, `libc++_shared.so` (both ABIs) and the generated Kotlin into `app/src/main/java/rustlib/vec_embed_android/`.

---

## Files

Source: `android_app/vec_embed_android/{Cargo.toml,uniffi.toml,build_android.sh,copy_model_to_assets.sh,src/lib.rs,src/errors.rs,src/embed_model.rs,src/bin/uniffi-bindgen.rs}`; `app/src/main/java/z/zndroid/embed/{Embedder.kt,VecEmbed.kt}`; `app/src/main/java/z/zndroid/MainPages/SearchPage.kt`; `app/src/main/java/z/zndroid/MainPages/SettingsPage.kt` (Recalc all pages row, SearchButton); `app/src/main/java/z/zndroid/MainPages/NavPage.kt` (search button); `app/src/main/java/z/zndroid/MainApplication.kt` (Embedder.init, periodic task); `app/src/main/java/z/zndroid/db/reads/Reads.kt` (searchBlocks, getAllPageIds, getAllPageVecEmbeds); `app/src/main/java/z/zndroid/executor/TableWrites.kt` (setPageVecEmbed); `app/src/main/java/z/zndroid/db/schema/TableDescriptors.kt` (PagesTableSchema.vecEmbed).

Related docs: `docs/android.md` (root), `embed_server/doc.md` and `embed_server/format.md` in the ZakkeN root, web's `cqrs_state_synchronization/web_interface/src/vec_embed/`.

Does not matter: `app/src/main/assets/embed_model/` contents (data, regenerate from embed_server cache), `vec_embed_android/target/` and `vec_embed_android/android_output_folder/`.
