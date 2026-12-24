package z.zndroid.embed

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import z.zndroid.DbManager
import z.zndroid.WriteLock
import z.zndroid.db.reads.getAllPageIds
import z.zndroid.db.reads.getAllPageVecEmbeds
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getTitlesForPageIds
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.executor.setPageVecEmbed

/**
 * Android port of web's vec_embed/ (recalc.rs, semantic_search.rs, task.rs).
 * A page's vector is its block texts (title included, in page order) joined
 * with newlines by the Rust embedder; it is stored in pages.vec_embed as raw
 * little-endian f32 bytes. Derived data: no love letter, no menu tick.
 */

data class SemanticSearchHit(
    val pageId: String,
    val title: String,
    val score: Float
)

private const val RECALC_EVERY_MS = 60_000L

/**
 * Embeds the given block texts and saves the vector to the page's vec_embed
 * column. An empty block list is skipped, like web's recalc. Failures only log.
 */
suspend fun recalcPageFromBlockTexts(pageId: String, blockTexts: List<String>) {
    if (blockTexts.isEmpty()) return
    val bytes = Embedder.embedBlocks(blockTexts).getOrElse { e ->
        android.util.Log.e(
            "VecEmbed",
            "err_msg=embed request for page $pageId failed: ${e.message}, method=recalcPageFromBlockTexts, file=VecEmbed.kt",
        )
        return
    }
    val write = runCatching {
        WriteLock.withLock {
            DbManager.withTransaction {
                setPageVecEmbed(pageId, bytes)
            }.getOrThrow()
        }
    }
    write.onFailure { e ->
        android.util.Log.e(
            "VecEmbed",
            "err_msg=saving vec_embed for page $pageId failed: ${e.message}, method=recalcPageFromBlockTexts, file=VecEmbed.kt",
        )
    }
}

/**
 * Recalcs vec_embed for every page in the db, reading blocks from the db.
 * Open pages are flushed first so their pending edits are in the mirror rows.
 */
suspend fun recalcAllPages(): Result<Unit> {
    for (pageId in OpenPageRegistry.openPageIds()) {
        val session = OpenPageRegistry.get(pageId) ?: continue
        session.flush().onFailure { e ->
            return Result.failure(Exception("flushing the batcher failed: ${e.message}"))
        }
    }
    val pageIds = getAllPageIds().getOrElse { return Result.failure(it) }
    for (pageId in pageIds) {
        val blocks = getBlocksForPageOrdered(pageId).getOrElse {
            return Result.failure(Exception("reading blocks of page $pageId failed: ${it.message}"))
        }
        recalcPageFromBlockTexts(pageId, blocks.map { it.content })
    }
    return Result.success(Unit)
}

/**
 * Re-embeds the currently open pages, like web's task.rs. The tick runs every
 * 60 seconds from MainApplication; nothing else calls it.
 */
fun spawnTaskToRecalcVecEmbeddingsEveryMinute(scope: CoroutineScope) {
    scope.launch(Dispatchers.IO) {
        while (isActive) {
            delay(RECALC_EVERY_MS)
            recalcOpenPages()
        }
    }
}

private suspend fun recalcOpenPages() {
    for (pageId in OpenPageRegistry.openPageIds()) {
        val session = OpenPageRegistry.get(pageId) ?: continue
        val blockTexts = session.rows.map { it.textFieldValue.text }
        recalcPageFromBlockTexts(pageId, blockTexts)
    }
}

/**
 * Embeds the query and scores every page's stored vec_embed against it by
 * cosine similarity, best first. Same error text as web when nothing is stored.
 */
suspend fun semanticSearch(query: String): Result<List<SemanticSearchHit>> {
    val queryBytes = Embedder.embedBlocks(listOf(query)).getOrElse {
        return Result.failure(it)
    }
    val queryVector = bytesToF32s(queryBytes)
    val stored = getAllPageVecEmbeds().getOrElse {
        return Result.failure(Exception("${it.message}"))
    }
    if (stored.isEmpty()) {
        return Result.failure(Exception("no embeddings stored yet, click recalc all pages"))
    }
    val hits = stored.map { (pageId, blob) ->
        SemanticSearchHit(
            pageId = pageId,
            title = "",
            score = cosineSimilarity(queryVector, bytesToF32s(blob)),
        )
    }.sortedByDescending { it.score }.toMutableList()
    val titles = getTitlesForPageIds(hits.map { it.pageId }).getOrElse {
        return Result.failure(Exception("${it.message}"))
    }
    return Result.success(
        hits.map { hit ->
            hit.copy(title = titles[hit.pageId] ?: hit.pageId)
        }
    )
}

private fun bytesToF32s(bytes: ByteArray): FloatArray {
    val out = FloatArray(bytes.size / 4)
    for (i in out.indices) {
        val o = i * 4
        val bits = (bytes[o].toInt() and 0xff) or
            ((bytes[o + 1].toInt() and 0xff) shl 8) or
            ((bytes[o + 2].toInt() and 0xff) shl 16) or
            ((bytes[o + 3].toInt() and 0xff) shl 24)
        out[i] = Float.fromBits(bits)
    }
    return out
}

private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.isEmpty() || a.size != b.size) return 0.0f
    var dot = 0.0f
    var normA = 0.0f
    var normB = 0.0f
    for (i in a.indices) {
        dot += a[i] * b[i]
        normA += a[i] * a[i]
        normB += b[i] * b[i]
    }
    if (normA == 0.0f || normB == 0.0f) return 0.0f
    return dot / (kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB))
}
