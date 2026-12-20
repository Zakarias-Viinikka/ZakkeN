package z.zndroid.editor

import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.db.reads.BlockMirrorRow

// Bringing a page's visible rows in line with the db mirror after a remote
// letter was merged into the page.

/**
 * A remote letter was merged into this page's boss and the db mirror.
 * Bring the visible rows in line with the mirror, keeping the row
 * objects (so focus and cursor survive) for blocks that still exist.
 *
 * If local edits are still queued, flush first, then re-read the
 * mirror via [fetchMirror]. The mirror the caller captured may be
 * stale by the time the flush finishes; fetching after the flush
 * guarantees the rows we apply match the DB. On flush failure
 * [batcher] has already called onFailure (which reloads the page);
 * we do not apply rows on that path. Safe to call from any thread;
 * the row mutation runs on Main.
 */
suspend fun PageSession.applyRemoteRowsFromMirror(fetchMirror: suspend () -> List<BlockMirrorRow>) {
    if (batcher.hasPending()) {
        val result = batcher.flush()
        if (result.isFailure) return
    }
    val mirror = fetchMirror()
    withContext(Dispatchers.Main) { applyRemoteRowsNow(mirror) }
}

private fun PageSession.applyRemoteRowsNow(mirrorRows: List<BlockMirrorRow>) {
    val byId = rows.associateBy { it.blockId }
    val caller = plexgetPageInputQueueCallerHandle()
    val next = mirrorRows.map { m ->
        val row = byId[m.blockId] ?: return@map BlockRow(m.blockId, m.isTitle, m.content, m.meta)
        if (row.meta != m.meta) {
            row.meta = m.meta
        }
        val current = row.textFieldValue
        if (current.text != m.content) {
            val end = m.content.length
            row.textFieldValue = current.copy(
                text = m.content,
                selection = TextRange(
                    current.selection.start.coerceAtMost(end),
                    current.selection.end.coerceAtMost(end)
                )
            )
            // The mirror is written first because it is the app's copy of
            // what the db now holds; getting it into the editor goes through
            // the reconcile rule and nothing else. The executor decides,
            // against the editor's text at that moment, whether it is safe to
            // push: if the editor moved ahead on its own, the editor wins.
            if (caller == null) {
                android.util.Log.e(
                    "PageSession",
                    "err_msg=page input queue is not initialized, so block ${m.blockId} " +
                        "was not reconciled, method=applyRemoteRowsNow, " +
                        "file=editor/page_session_remote_rows.kt",
                )
            } else {
                caller.pushReconcileBlockWithContent(m.blockId, 0)
            }
        }
        row
    }
    val same = next.size == rows.size && next.indices.all { next[it] === rows[it] }
    if (!same) {
        rows.clear()
        rows.addAll(next)
    }
}
