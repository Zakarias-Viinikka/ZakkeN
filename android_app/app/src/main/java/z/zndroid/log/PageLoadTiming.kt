package z.zndroid.log

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * One page open, timed inside the app.
 *
 * The clock starts in ViewPage's load coroutine, so no adb round trip is inside
 * the number. Every milestone is an offset from that start in milliseconds. The
 * record is published (and logged) once every block's editor has reported ready,
 * because a page a user cannot type into is not loaded; `loading_done` is there
 * to separate "the spinner went away" from "the editors are up".
 *
 * The e2e harness reads the last record back through the debug command
 * `page_load_timing`. This file only measures; it decides nothing.
 */
object PageLoadTiming {
    private const val TAG = "PAGE_LOAD_TIMING"

    private val lock = Any()
    private var startNanos: Long = 0L
    private var pageId: String = ""
    private val marks = LinkedHashMap<String, Long>()
    private var expectedBlocks: Set<String> = emptySet()
    private val readyBlocks = LinkedHashSet<String>()
    private var blockCount: Int = 0
    private var lastRecord: JSONObject? = null

    /** Start a new record for [page]. A previous record is dropped. */
    fun start(page: String) {
        synchronized(lock) {
            startNanos = System.nanoTime()
            pageId = page
            marks.clear()
            expectedBlocks = emptySet()
            readyBlocks.clear()
            blockCount = 0
            lastRecord = null
            markLocked("load_start")
        }
    }

    /** Record a milestone. The first call under a name wins. */
    fun mark(name: String) {
        synchronized(lock) {
            if (startNanos == 0L) return
            markLocked(name)
        }
    }

    /**
     * Record a milestone, replacing any earlier value under the same name.
     *
     * `mark` keeps the first call, which is right for "when did X first
     * happen". This keeps the latest, which is what a "…_last" name wants: when
     * the whole batch of per-block calls was done.
     */
    fun update(name: String) {
        synchronized(lock) {
            if (startNanos == 0L) return
            marks[name] = (System.nanoTime() - startNanos) / 1_000_000L
        }
    }

    /**
     * The block ids this open will compose an editor for, taken from the
     * session once its rows are final (queueEmptyBody included).
     */
    fun expectBlocks(page: String, blockIds: List<String>) {
        synchronized(lock) {
            if (startNanos == 0L || page != pageId) return
            expectedBlocks = blockIds.toSet()
            blockCount = blockIds.size
            markLocked("blocks_expected")
            if (blockIds.isEmpty()) {
                // Nothing will ever report ready, so the page is as loaded as it
                // gets. ViewPage shows its own popup for this case.
                markLocked("all_editors_ready")
                publishLocked()
            }
        }
    }

    /**
     * Called from EditableBlock's onReady, once per mounted editor.
     *
     * The record is published when the FIRST editor is ready, not when every
     * one is. A block's editor is built the first time the block is near the
     * viewport, so on a page taller than the screen the rest arrive as the user
     * scrolls, and waiting for them would measure the whole page rather than
     * the page opening. `total_ms` is that first-editor time because that is
     * when the top of the page can be read and typed into.
     *
     * `all_editors_ready` is still marked if it happens, so a page that fits on
     * one screen keeps its number too.
     */
    fun editorReady(page: String, blockId: String) {
        synchronized(lock) {
            if (startNanos == 0L || page != pageId) return
            if (expectedBlocks.isEmpty()) return
            if (!readyBlocks.add(blockId)) return
            if (marks.containsKey("first_editor_ready")) {
                // Already published. Note the whole page only if it gets there.
                if (!marks.containsKey("all_editors_ready") &&
                    readyBlocks.containsAll(expectedBlocks)
                ) {
                    markLocked("all_editors_ready")
                }
                return
            }
            markLocked("first_editor_ready")
            publishLocked()
            if (readyBlocks.containsAll(expectedBlocks)) markLocked("all_editors_ready")
        }
    }

    /** The most recent published record, or null if no page finished loading. */
    fun last(): JSONObject? = synchronized(lock) { lastRecord }

    private fun markLocked(name: String) {
        if (marks.containsKey(name)) return
        marks[name] = (System.nanoTime() - startNanos) / 1_000_000L
    }

    private fun publishLocked() {
        val arr = JSONArray()
        for ((name, at) in marks) {
            arr.put(JSONObject().put("name", name).put("ms", at))
        }
        val record = JSONObject()
            .put("page_id", pageId)
            .put("block_count", blockCount)
            .put("complete", true)
            .put("total_ms", marks["first_editor_ready"] ?: JSONObject.NULL)
            .put("marks", arr)
        lastRecord = record
        Log.i(TAG, "PageLoadTiming page=$pageId total_ms=${record.opt("total_ms")} blocks=$blockCount marks=$arr")
    }
}
