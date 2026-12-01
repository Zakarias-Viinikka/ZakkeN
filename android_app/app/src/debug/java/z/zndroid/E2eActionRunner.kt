package z.zndroid

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.editor.E2eEditorRegistry
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import z.zndroid.markdown_conversion.Cm
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Debug-only. The e2e harness's action system: one broadcast carries a whole
 * list of steps and the app runs them back to back, pacing them itself. That
 * is the only way a test can land two edits inside one 500 ms batcher window,
 * because each adb broadcast costs 100-200 ms of round trip.
 *
 * Every step that touches the editor goes through the JS test hooks in
 * `markdown_js/src/editor.js` (`cmBridge.userType` / `userKey` / `userClear`),
 * which produce ordinary CM6 transactions, so the whole downstream path
 * (updateListener -> "changes" -> EditableBlock -> PageSession -> PageBatcher
 * -> mirror) behaves exactly as it does for a real keypress.
 *
 * Block references: "row" indexes session.rows at execution time (0 = title,
 * 1 = first body, -1 = last) or "id" names a block literally. Row indices are
 * how a script addresses blocks that Enter created, whose ids are random.
 *
 * Pacing: "burst" (default) runs steps back to back. "drained" waits for the
 * editor to have handled every event before the next step. A list that passes
 * drained but fails burst is a race, which is the whole point of the mode.
 *
 * Settle: after the last step, wait for zero events in flight, two frames,
 * and an idle batcher. Idle means the real 500 ms debounce fired on its own -
 * never force a flush here, that would change batch composition and hide
 * exactly the batching bugs these runs are looking for.
 */
object E2eActionRunner {
    private const val TAG = "E2E"

    private const val STEP_TIMEOUT_MS = 2_000L
    private const val SETTLE_TIMEOUT_MS = 8_000L
    private const val JS_CALL_TIMEOUT_MS = 2_000L

    private val REPORTED_KEYS = setOf("Enter", "Backspace", "Delete", "ArrowUp", "ArrowDown")

    // ---- run_steps -------------------------------------------------------

    suspend fun runSteps(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "run_steps needs page_id")
        val stepsArray = args.optJSONArray("steps") ?: JSONArray()
        val pace = args.optString("pace", "burst")
        if (pace != "burst" && pace != "drained") {
            throw CommandFailure("bad_args", "pace must be burst or drained, got '$pace'")
        }
        val settle = args.optBoolean("settle", true)

        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        val staleBefore = E2eEditorRegistry.staleDrops()
        val unhandledKeys = JSONArray()

        for (i in 0 until stepsArray.length()) {
            val step = stepsArray.optJSONObject(i)
                ?: throw CommandFailure("bad_args", "step $i is not an object")
            try {
                runStep(session, step)
            } catch (e: CommandFailure) {
                throw stepFailure(i, step, e.detail)
            }
            val key = step.optString("op") == "key"
            if (key && lastKeyHandled == false) {
                unhandledKeys.put(JSONObject().put("step", i).put("key", step.optString("key", "")))
            }
            if (pace == "drained" && !waitDrained(SETTLE_TIMEOUT_MS)) {
                throw stepFailure(i, step, "the editor never drained its in-flight events")
            }
        }

        val settled = if (settle) awaitSettled(session) else false
        return JSONObject()
            .put("steps", stepsArray.length())
            .put("settled", settled)
            .put("pace", pace)
            .put("stale_drops", E2eEditorRegistry.staleDrops() - staleBefore)
            .put("inflight", E2eEditorRegistry.inflightEvents())
            .put("unhandled_keys", unhandledKeys)
    }

    private suspend fun runStep(session: PageSession, step: JSONObject) {
        when (step.optString("op", "")) {
            "type" -> {
                val blockId = resolveBlockId(session, step)
                val text = step.optString("text", "")
                val gap = step.optLong("gap_ms", 0L)
                if (gap <= 0L) {
                    typeIn(blockId, text)
                } else {
                    for (ch in codePoints(text)) {
                        typeIn(blockId, ch)
                        delay(gap)
                    }
                }
            }

            "key" -> {
                val blockId = resolveBlockId(session, step)
                val key = step.optString("key", "")
                if (key !in REPORTED_KEYS) {
                    throw CommandFailure("bad_args", "key must be one of $REPORTED_KEYS, got '$key'")
                }
                awaitEditor(blockId)
                lastKeyHandled = awaitJs<Boolean>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userKey(blockId, key, cb) }
            }

            "caret" -> {
                val blockId = resolveBlockId(session, step)
                val offset = step.optInt("offset", 0)
                awaitEditor(blockId)
                withContext(Dispatchers.Main) { Cm.setSelection(blockId, offset, offset) }
            }

            "clear" -> {
                val blockId = resolveBlockId(session, step)
                awaitEditor(blockId)
                if (awaitJs<Boolean>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userClear(blockId, cb) } == null) {
                    throw CommandFailure("timeout", "clear on $blockId never answered")
                }
            }

            "delete_block" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onDeleteBlock(index)
                }
            }

            "move_up" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onMoveUp(index)
                }
            }

            "move_down" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onMoveDown(index)
                }
            }

            "pause" -> {
                val ms = step.optLong("ms", 0L)
                if (ms > 0L) delay(ms)
            }

            else -> throw CommandFailure("bad_args", "unknown op '${step.optString("op")}'")
        }
    }

    @Volatile
    private var lastKeyHandled: Boolean? = null

    private fun stepFailure(index: Int, step: JSONObject, reason: String): CommandFailure {
        val where = when {
            step.has("row") -> "row ${step.optInt("row")}"
            step.has("id") -> "id ${step.optString("id")}"
            else -> "no block"
        }
        val detail = "step $index (op=${step.optString("op")}, $where): $reason"
        Log.e(TAG, "run_steps failed: $detail")
        return CommandFailure("step_failed", detail)
    }

    // ---- block addressing ------------------------------------------------

    private suspend fun resolveBlockId(session: PageSession, step: JSONObject): String {
        val id = step.optString("id", "")
        if (id.isNotEmpty()) return id
        if (!step.has("row")) {
            throw CommandFailure("bad_args", "the step needs \"row\" or \"id\"")
        }
        val row = step.optInt("row")
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val blockId = withContext(Dispatchers.Main) {
                val index = if (row < 0) session.rows.size + row else row
                session.rows.getOrNull(index)?.blockId
            }
            if (blockId != null) return blockId
            delay(10)
        }
        throw CommandFailure("timeout", "row $row never existed")
    }

    private suspend fun resolveIndex(session: PageSession, step: JSONObject): Int {
        val row = if (step.has("row")) {
            step.optInt("row")
        } else {
            val id = step.optString("id", "")
            if (id.isEmpty()) throw CommandFailure("bad_args", "the step needs \"row\" or \"id\"")
            val index = withContext(Dispatchers.Main) {
                session.rows.indexOfFirst { it.blockId == id }
            }
            if (index < 0) throw CommandFailure("bad_args", "no open row has block id $id")
            return index
        }
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val index = withContext(Dispatchers.Main) {
                if (row < 0) session.rows.size + row else row
            }
            if (index in 0 until withContext(Dispatchers.Main) { session.rows.size }) return index
            delay(10)
        }
        throw CommandFailure("timeout", "row $row never existed")
    }

    private fun codePoints(text: String): List<String> {
        val out = ArrayList<String>(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chars = Character.charCount(cp)
            out.add(text.substring(i, i + chars))
            i += chars
        }
        return out
    }

    // ---- JS calls (suspending wrappers over Cm's callbacks) --------------

    private suspend fun typeIn(blockId: String, text: String) {
        awaitEditor(blockId)
        val typed = awaitJs<Int>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userType(blockId, text, cb) }
            ?: throw CommandFailure("timeout", "type into $blockId never answered")
        if (typed == 0 && text.isNotEmpty()) {
            throw CommandFailure("editor_not_open", "block $blockId has no live editor")
        }
    }

    /**
     * Wait until the block has a WebView at all. A block an Enter just
     * created gets one when its EditableBlock composes; before that Cm drops
     * a call silently, so a step that lands in the new block has to wait for
     * it the same way it waits for the row to exist. Waiting for actual
     * readiness is not needed: Cm queues a call made during the page load.
     */
    private suspend fun awaitEditor(blockId: String) {
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (Cm.hasEditor(blockId)) return
            delay(10)
        }
        throw CommandFailure("timeout", "block $blockId never got an editor")
    }

    private suspend fun <T> awaitJs(timeoutMs: Long, start: ((T) -> Unit) -> Unit): T? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<T> { cont ->
                start { value -> if (cont.isActive) cont.resume(value) }
            }
        }

    // ---- settling --------------------------------------------------------

    private suspend fun waitDrained(budgetMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            if (E2eEditorRegistry.inflightEvents() == 0) break
            delay(10)
        }
        if (E2eEditorRegistry.inflightEvents() != 0) return false
        // AndroidUiDispatcher carries Compose's frame clock, which is what
        // withFrameNanos needs; plain Dispatchers.Main does not have one.
        withContext(AndroidUiDispatcher.Main) { withFrameNanos { } }
        return true
    }

    /** Zero in flight, two frames, then an idle batcher (the debounce fired). */
    private suspend fun awaitSettled(session: PageSession): Boolean {
        val deadline = System.currentTimeMillis() + SETTLE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && E2eEditorRegistry.inflightEvents() != 0) {
            delay(10)
        }
        if (E2eEditorRegistry.inflightEvents() != 0) return false
        withContext(AndroidUiDispatcher.Main) {
            withFrameNanos { }
            withFrameNanos { }
        }
        while (System.currentTimeMillis() < deadline) {
            if (session.isIdle() && E2eEditorRegistry.inflightEvents() == 0) return true
            delay(10)
        }
        return session.isIdle()
    }

    private suspend fun requireSession(pageId: String, budgetMs: Long): PageSession {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            OpenPageRegistry.get(pageId)?.let { return it }
            delay(10)
        }
        throw CommandFailure("editor_not_open", "page $pageId is not open")
    }

    // ---- await_page_ready ------------------------------------------------

    suspend fun awaitPageReady(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "await_page_ready needs page_id")
        val budgetMs = args.optLong("timeout_ms", SETTLE_TIMEOUT_MS)
        val deadline = System.currentTimeMillis() + budgetMs
        var lastProblem = "the page never opened"
        while (System.currentTimeMillis() < deadline) {
            val session = OpenPageRegistry.get(pageId)
            if (session == null) {
                lastProblem = "page $pageId is not open"
                delay(20)
                continue
            }
            val blockIds = withContext(Dispatchers.Main) { session.rows.map { it.blockId } }
            val missing = blockIds.filter {
                E2eEditorRegistry.find(it) == null || !Cm.isReady(it)
            }
            if (missing.isEmpty()) {
                return JSONObject().put("ready", true).put("blocks", blockIds.size)
            }
            lastProblem = "editors not ready for ${missing.size} block(s): ${missing.take(3)}"
            delay(20)
        }
        throw CommandFailure("timeout", lastProblem)
    }

    // ---- await_block_text ------------------------------------------------

    suspend fun awaitBlockText(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        val wanted = args.optString("text", "")
        if (pageId.isEmpty() || blockId.isEmpty()) {
            throw CommandFailure("bad_args", "await_block_text needs page_id and block_id")
        }
        val budgetMs = args.optLong("timeout_ms", 6_000L)
        val deadline = System.currentTimeMillis() + budgetMs
        var lastSeen: String? = null
        while (System.currentTimeMillis() < deadline) {
            val rows = getBlocksForPageOrdered(pageId).getOrThrow()
            lastSeen = rows.firstOrNull { it.blockId == blockId }?.content
            if (lastSeen == wanted) {
                return JSONObject().put("text", lastSeen)
            }
            delay(20)
        }
        throw CommandFailure(
            "timeout",
            "expected ${JSONObject.quote(wanted)}, saw ${lastSeen?.let { JSONObject.quote(it) } ?: "no such block"}"
        )
    }

    // ---- editor_state ----------------------------------------------------

    suspend fun editorState(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "editor_state needs page_id")
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        val mirror = getBlocksForPageOrdered(pageId).getOrThrow().associateBy { it.blockId }
        val rows = withContext(Dispatchers.Main) {
            session.rows.map { Triple(it.blockId, it.isTitle, it.textFieldValue.text) }
        }
        val out = JSONArray()
        for ((blockId, isTitle, shadow) in rows) {
            val cm = awaitJs<String>(JS_CALL_TIMEOUT_MS) { cb -> Cm.getText(blockId, cb) }
            out.put(
                JSONObject()
                    .put("block_id", blockId)
                    .put("is_title", isTitle)
                    .put("shadow", shadow)
                    .put("cm", cm ?: JSONObject.NULL)
                    .put("mirror", mirror[blockId]?.content ?: JSONObject.NULL)
            )
        }
        return JSONObject()
            .put("rows", out)
            .put("stale_drops", E2eEditorRegistry.staleDrops())
            .put("inflight", E2eEditorRegistry.inflightEvents())
    }

    // ---- focus_block -----------------------------------------------------

    /**
     * Focus a block's editor and answer only once it really has focus: the
     * view holds Android focus and CM6 reports DOM focus. Replying earlier
     * made the tester sleep before `adb shell input text` so the IME had time
     * to arrive; this removes that sleep.
     */
    suspend fun focusBlock(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "focus_block needs block_id")
        val webView = E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure(
                "editor_not_open",
                "block $blockId has no live editor; is its page open?"
            )
        val offset = args.optInt("offset", -1)
        withContext(Dispatchers.Main) {
            if (offset >= 0) Cm.setSelection(blockId, offset, offset)
            Cm.focusKeepCaret(blockId)
            webView.requestFocus()
            webView.requestFocusFromTouch()
        }
        val budgetMs = args.optLong("timeout_ms", STEP_TIMEOUT_MS)
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            val viewFocused = withContext(Dispatchers.Main) { webView.hasFocus() }
            val cmFocused = awaitJs<Boolean>(500) { cb -> Cm.hasFocus(blockId, cb) } ?: false
            if (viewFocused && cmFocused) return JSONObject().put("focused", true)
            delay(10)
        }
        throw CommandFailure("not_ready", "block $blockId never took focus within ${budgetMs}ms")
    }

    /** Unused guard kept next to the constants it documents. */
    internal fun settleBudgetMs(): Long = TimeUnit.MILLISECONDS.toMillis(SETTLE_TIMEOUT_MS)
}
