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
import z.zndroid.markdown_conversion.Cm
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.keyboard.KeyboardInput
import z.zndroid.keyboard.PressedKey
import z.zndroid.keyboard.sendKeyboardInput
import z.zndroid.page_input_executor.seqOfTheLastAppliedItem
import z.zndroid.editor.E2eEditorRegistry
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import kotlin.coroutines.resume

/**
 * Debug-only. The e2e harness's action system: one broadcast carries a whole
 * list of steps and the app runs them back to back, pacing them itself. That
 * is the only way a test can land two edits inside one 500 ms batcher window,
 * because each adb broadcast costs 100-200 ms of round trip.
 *
 * `type` and `key` steps call `sendKeyboardInput`, the function a finger on the
 * in-app keyboard reaches, so they take the whole real path. A step with no
 * "row" or "id" goes to the block the keyboard is receiving for.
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
 *
 * The other e2e commands live in the e2e_actions folder's objects (editor
 * await/state, markers, groups, taps and menus). They share the helpers on
 * this object: requireSession, awaitEditor, awaitJs and the timeouts below.
 */
object E2eActionRunner {
    internal const val TAG = "E2E"

    internal const val STEP_TIMEOUT_MS = 2_000L
    internal const val SETTLE_TIMEOUT_MS = 8_000L
    internal const val JS_CALL_TIMEOUT_MS = 2_000L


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
                // Steps that bypass the queue must not overtake queued keys.
                if (step.optString("op") !in setOf("type", "key", "pause") &&
                    !awaitQueueDrained(session, SETTLE_TIMEOUT_MS)
                ) {
                    throw CommandFailure("timeout", "the input queue never drained")
                }
                runStep(session, step)
            } catch (e: CommandFailure) {
                throw stepFailure(i, step, e.detail)
            }
            if (pace == "drained" && !waitDrained(session, SETTLE_TIMEOUT_MS)) {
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
                val pressed = PressedKey.entries.firstOrNull { it.name == key }
                    ?: throw CommandFailure(
                        "bad_args",
                        "key must be one of ${PressedKey.entries}, got '$key'",
                    )
                awaitEditor(blockId)
                sendKeyboardInput(blockId, KeyboardInput.KeyPress(pressed))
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
            return ReceivingInput.current()
                ?: throw CommandFailure("bad_args", "no \"row\" or \"id\", and the keyboard is down")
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
        for (ch in codePoints(text)) sendKeyboardInput(blockId, KeyboardInput.TypedText(ch))
    }

    /** Everything queued so far has been applied and has reached the editor. */
    internal suspend fun awaitQueueDrained(blockId: String, budgetMs: Long): Boolean {
        val caller = plexgetPageInputQueueCallerHandle() ?: return false
        val marker = caller.pushMarkerAndReturnItsSeq(blockId)
        val done = withTimeoutOrNull(budgetMs) {
            while (seqOfTheLastAppliedItem.get() < marker) delay(10)
            true
        } ?: false
        // A read is ordered after every insert already posted to the WebView.
        if (done) Cm.getText(blockId)
        return done
    }

    internal suspend fun awaitQueueDrained(session: PageSession, budgetMs: Long): Boolean =
        awaitQueueDrained(
            withContext(Dispatchers.Main) { session.rows.first().blockId },
            budgetMs,
        )

    /**
     * Wait until the block has a WebView at all. A block an Enter just
     * created gets one when its EditableBlock composes; before that Cm drops
     * a call silently, so a step that lands in the new block has to wait for
     * it the same way it waits for the row to exist. Waiting for actual
     * readiness is not needed: Cm queues a call made during the page load.
     */
    internal suspend fun awaitEditor(blockId: String) {
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (Cm.hasEditor(blockId)) return
            delay(10)
        }
        throw CommandFailure("timeout", "block $blockId never got an editor")
    }

    internal suspend fun <T> awaitJs(timeoutMs: Long, start: ((T) -> Unit) -> Unit): T? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<T> { cont ->
                start { value -> if (cont.isActive) cont.resume(value) }
            }
        }

    // ---- settling --------------------------------------------------------

    private suspend fun waitDrained(session: PageSession, budgetMs: Long): Boolean {
        if (!awaitQueueDrained(session, budgetMs)) return false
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
        if (!awaitQueueDrained(session, SETTLE_TIMEOUT_MS)) return false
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

    internal suspend fun requireSession(pageId: String, budgetMs: Long): PageSession {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            OpenPageRegistry.get(pageId)?.let { return it }
            delay(10)
        }
        throw CommandFailure("editor_not_open", "page $pageId is not open")
    }
}