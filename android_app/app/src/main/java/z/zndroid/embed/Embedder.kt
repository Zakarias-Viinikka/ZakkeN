package z.zndroid.embed

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rustlib.vec_embed_android.embedBlocks as rustEmbedBlocks
import rustlib.vec_embed_android.embedderReady
import rustlib.vec_embed_android.initEmbedder
import java.io.File

/**
 * Owns the on-device embedding model. The model files are bundled in
 * assets/embed_model (all-MiniLM-L6-v2, same as embed_server) and extracted to
 * filesDir/embed_model once; the Rust side (android_app/vec_embed_android) loads them from there
 * and keeps one ONNX session for the process.
 */
object Embedder {
    private const val MODEL_ASSET_DIR = "embed_model"
    private const val TAG = "Embedder"
    private val MODEL_FILES = listOf(
        "model.onnx",
        "config.json",
        "special_tokens_map.json",
        "tokenizer_config.json",
        "tokenizer.json",
    )

    fun isReady(): Boolean = embedderReady()

    /**
     * Extracts the bundled model files (if not already there) and initializes
     * the embedding session. Call once from MainApplication on a background
     * thread. Failures are logged; isReady() stays false and every embed call
     * returns an error.
     */
    fun init(context: Context) {
        if (embedderReady()) return
        try {
            val dir = File(context.filesDir, MODEL_ASSET_DIR)
            dir.mkdirs()
            for (name in MODEL_FILES) {
                val out = File(dir, name)
                val assetSize = context.assets.open("$MODEL_ASSET_DIR/$name").use { it.available().toLong() }
                if (!out.exists() || out.length() != assetSize) {
                    context.assets.open("$MODEL_ASSET_DIR/$name").use { input ->
                        out.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            initEmbedder(dir.absolutePath)
            Log.i(TAG, "embedding model initialized")
        } catch (e: Exception) {
            Log.e(
                TAG,
                "err_msg=${e.message}, method=init, file=Embedder.kt",
            )
        }
    }

    /**
     * Embeds the block texts as one page vector (blocks joined with newlines),
     * returning raw little-endian f32 bytes. Must be called off the main thread.
     */
    suspend fun embedBlocks(blocks: List<String>): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            if (!embedderReady()) {
                return@withContext Result.failure(Exception("embedding model is not ready"))
            }
            try {
                Result.success(rustEmbedBlocks(blocks))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
}
