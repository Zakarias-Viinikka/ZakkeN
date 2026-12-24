//! On-device text embeddings. Same model as embed_server: all-MiniLM-L6-v2,
//! mean pooled, 384 floats, returned as raw little-endian f32 bytes.
//!
//! The ONNX Runtime session lives in a global, created by `init_embedder` with
//! the five model files read from a directory (Android extracts them from
//! assets once into filesDir). One Mutex, one model: the same shape as
//! embed_server's single owner thread.

use std::path::Path;
use std::sync::{Mutex, OnceLock};

use fastembed::{
    AutoDevicePolicy, InitOptionsUserDefined, Pooling, TextEmbedding, TokenizerFiles,
    UserDefinedEmbeddingModel,
};

use crate::errors::{EmbedError, err};

static EMBEDDER: OnceLock<Mutex<TextEmbedding>> = OnceLock::new();

fn read_model_file(dir: &Path, name: &str) -> Result<Vec<u8>, EmbedError> {
    std::fs::read(dir.join(name)).map_err(|e| {
        err(
            format!("failed to read model file {} in {}: {e}", name, dir.display()),
            "read_model_file",
        )
    })
}

/// Loads the model files from `model_dir` and creates the embedding session.
/// Fails if called a second time.
#[uniffi::export]
pub fn init_embedder(model_dir: String) -> Result<(), EmbedError> {
    let dir = Path::new(&model_dir);
    let onnx_file = read_model_file(dir, "model.onnx")?;
    let tokenizer_files = TokenizerFiles {
        tokenizer_file: read_model_file(dir, "tokenizer.json")?,
        config_file: read_model_file(dir, "config.json")?,
        special_tokens_map_file: read_model_file(dir, "special_tokens_map.json")?,
        tokenizer_config_file: read_model_file(dir, "tokenizer_config.json")?,
    };
    let model = UserDefinedEmbeddingModel::new(onnx_file, tokenizer_files).with_pooling(Pooling::Mean);
    let options = InitOptionsUserDefined::new().with_auto_device(AutoDevicePolicy::PreferCPU);
    let embedder = TextEmbedding::try_new_from_user_defined(model, options)
        .map_err(|e| err(format!("failed to load embedding model: {e}"), "init_embedder"))?;
    EMBEDDER
        .set(Mutex::new(embedder))
        .map_err(|_| err("init_embedder was called twice", "init_embedder"))
}

/// True once `init_embedder` succeeded.
#[uniffi::export]
pub fn embedder_ready() -> bool {
    EMBEDDER.get().is_some()
}

/// Embeds the page's block texts: joins them with newlines and returns one
/// embedding as raw little-endian f32 bytes. An empty block list is an error,
/// like embed_server's 400.
#[uniffi::export]
pub fn embed_blocks(blocks: Vec<String>) -> Result<Vec<u8>, EmbedError> {
    if blocks.is_empty() {
        return Err(err("empty block list", "embed_blocks"));
    }
    let embedder = EMBEDDER
        .get()
        .ok_or_else(|| err("embedder is not initialized", "embed_blocks"))?;
    let text = blocks.join("\n");
    let mut guard = embedder
        .lock()
        .map_err(|_| err("embedder mutex was poisoned", "embed_blocks"))?;
    let mut vectors = guard
        .embed(vec![text], None)
        .map_err(|e| err(format!("embed failed: {e}"), "embed_blocks"))?;
    let vector = vectors
        .pop()
        .ok_or_else(|| err("embed returned no vector", "embed_blocks"))?;
    Ok(vector.iter().flat_map(|f| f.to_le_bytes()).collect())
}
